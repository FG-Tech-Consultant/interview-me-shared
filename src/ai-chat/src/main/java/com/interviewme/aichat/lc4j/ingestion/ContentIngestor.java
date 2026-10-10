package com.interviewme.aichat.lc4j.ingestion;

import com.interviewme.aichat.lc4j.embedding.NomicPrefixEmbeddingModel;
import com.interviewme.aichat.lc4j.retrieval.ContentEmbeddingStore;
import com.interviewme.aichat.lc4j.retrieval.DocumentChunkStore;
import com.interviewme.aichat.lc4j.retrieval.RagSegments;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.service.ChunkingService;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStoreIngestor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Spec 053 L-021 (C6) — the two ingestion pipelines over the LangChain4j stores:
 * <ul>
 *   <li><b>content</b>: whole unit → {@link TenantMetadataTransformer} → (no splitter: one segment)
 *       → {@link NomicPrefixEmbeddingModel} (DOCUMENT prefix) → {@link ContentEmbeddingStore}
 *       (native {@code ON CONFLICT} upsert), on LangChain4j's {@link EmbeddingStoreIngestor}. A blank
 *       text (which a LangChain4j {@code Document} cannot carry) takes the same steps by hand, so it
 *       is embedded and upserted exactly as before.</li>
 *   <li><b>chunks</b>: main's parent-child loop, in main's order — a short unit is one chunk; a long
 *       unit inserts each parent (no embedding) and then embeds and inserts its children one by one,
 *       before the next parent. A chunk whose embedding fails is stored with a NULL embedding (BM25
 *       still finds it). The order is load-bearing: row ids, and with them retrieval tie-breaks, and
 *       one embedding request per chunk are main's. {@code EmbeddingStoreIngestor} would split
 *       everything first (all parents inserted up front) and embed the children in one batch.</li>
 * </ul>
 */
@Component
@Slf4j
public class ContentIngestor {

    public static final int PARENT_CHUNK_SIZE = 2000;  // ~512 tokens
    public static final int CHILD_CHUNK_SIZE = 500;    // ~128 tokens
    public static final int OVERLAP = 100;

    private final ContentEmbeddingStore contentStore;
    private final DocumentChunkStore chunkStore;
    private final EmbeddingModel document;
    private final EmbeddingStoreIngestor contentIngestor;

    @Autowired
    public ContentIngestor(ContentEmbeddingStore contentStore, DocumentChunkStore chunkStore,
                           ObjectProvider<EmbeddingModel> embeddingModel) {
        this(contentStore, chunkStore, embeddingModel.getIfAvailable());
    }

    /** @param embeddingModel the raw platform model, or {@code null} (content ingestion disabled) */
    public ContentIngestor(ContentEmbeddingStore contentStore, DocumentChunkStore chunkStore,
                           EmbeddingModel embeddingModel) {
        this.contentStore = contentStore;
        this.chunkStore = chunkStore;
        this.document = embeddingModel == null ? null : NomicPrefixEmbeddingModel.document(embeddingModel);
        this.contentIngestor = document == null ? null : EmbeddingStoreIngestor.builder()
                .documentTransformer(TenantMetadataTransformer.forContentEmbedding())
                .embeddingModel(document)
                .embeddingStore(contentStore)
                .build();
    }

    /** {@code false} when no embedding model is configured (main: no EmbeddingClient). */
    public boolean canEmbedContent() {
        return contentIngestor != null;
    }

    /** Embeds one content unit and upserts its {@code content_embedding} row. Failures propagate. */
    public void ingestContent(long tenantId, ContentType type, long contentId, String text) {
        if (contentIngestor == null) {
            throw new IllegalStateException("no embedding model configured");
        }
        if (text == null || text.isBlank()) {
            TextSegment segment = TextSegment.from(text == null ? "" : text, metadata(tenantId, type, contentId));
            contentStore.add(document.embed(segment).content(), segment);
            return;
        }
        contentIngestor.ingest(TenantMetadataTransformer.document(tenantId, type.name(), contentId, text));
    }

    /** Splits, embeds (leniently) and stores the chunks of one content unit, in main's order. */
    public void ingestChunks(long tenantId, ContentType type, long contentId, String content) {
        Metadata base = metadata(tenantId, type, contentId);
        if (content.length() <= PARENT_CHUNK_SIZE) {
            chunkStore.add(embedLeniently(content), segment(content, base, null, 0));
            log.debug("Stored single chunk tenantId={} type={} contentId={}", tenantId, type, contentId);
            return;
        }
        List<String> parents = ChunkingService.splitText(content, PARENT_CHUNK_SIZE, OVERLAP);
        int childIndex = 0;
        for (int pi = 0; pi < parents.size(); pi++) {
            String parentText = parents.get(pi);
            // parents are context, not retrieval targets: stored without an embedding
            Long parentId = chunkStore.addParent(tenantId, type, contentId, pi, parentText);
            for (String childText : ChunkingService.splitText(parentText, CHILD_CHUNK_SIZE, OVERLAP / 2)) {
                chunkStore.add(embedLeniently(childText), segment(childText, base, parentId, childIndex++));
            }
        }
        log.info("Chunked content tenantId={} type={} contentId={} parents={} totalChildren={}",
                tenantId, type, contentId, parents.size(), childIndex);
    }

    /** The chunk's DOCUMENT embedding, or {@code null} (no model, or the call failed). */
    private Embedding embedLeniently(String text) {
        if (document == null) {
            return null;
        }
        try {
            return document.embed(text).content();
        } catch (Exception e) {
            log.warn("Embedding generation failed for chunk: {}", e.getMessage());
            return null;
        }
    }

    private static Metadata metadata(long tenantId, ContentType type, long contentId) {
        Metadata m = new Metadata();
        m.put(RagSegments.TENANT_ID, tenantId);
        m.put(RagSegments.CONTENT_TYPE, type.name());
        m.put(RagSegments.CONTENT_ID, contentId);
        return m;
    }

    private static TextSegment segment(String text, Metadata base, Long parentId, int index) {
        Metadata m = base.copy();
        if (parentId != null) {
            m.put(RagSegments.PARENT_CHUNK_ID, parentId.longValue());
        }
        m.put(RagSegments.CHUNK_INDEX, index);
        return TextSegment.from(text, m);
    }
}
