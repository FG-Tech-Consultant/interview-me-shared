package com.interviewme.aichat.lc4j.ingestion;

import com.interviewme.aichat.lc4j.embedding.NomicPrefixEmbeddingModel;
import com.interviewme.aichat.lc4j.retrieval.ContentEmbeddingStore;
import com.interviewme.aichat.lc4j.retrieval.DocumentChunkStore;
import com.interviewme.aichat.model.ContentType;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.EmbeddingStoreIngestor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Spec 053 L-021 (C6) — the two ingestion pipelines, on LangChain4j's {@link EmbeddingStoreIngestor}:
 * <ul>
 *   <li><b>content</b>: whole unit → {@link TenantMetadataTransformer} → (no splitter: one segment)
 *       → {@link NomicPrefixEmbeddingModel} (DOCUMENT prefix) → {@link ContentEmbeddingStore}
 *       (native {@code ON CONFLICT} upsert);</li>
 *   <li><b>chunks</b>: unit → {@link TenantMetadataTransformer} → {@link ParentChildDocumentSplitter}
 *       (parents stored un-embedded) → lenient DOCUMENT-prefixed embedding →
 *       {@link DocumentChunkStore}.</li>
 * </ul>
 */
@Component
@Slf4j
public class ContentIngestor {

    private final EmbeddingStoreIngestor contentIngestor;
    private final EmbeddingStoreIngestor chunkIngestor;

    @Autowired
    public ContentIngestor(ContentEmbeddingStore contentStore, DocumentChunkStore chunkStore,
                           ObjectProvider<EmbeddingModel> embeddingModel) {
        this(contentStore, chunkStore, embeddingModel.getIfAvailable());
    }

    /** @param embeddingModel the raw platform model, or {@code null} (content ingestion disabled) */
    public ContentIngestor(ContentEmbeddingStore contentStore, DocumentChunkStore chunkStore,
                           EmbeddingModel embeddingModel) {
        EmbeddingModel document = embeddingModel == null ? null : NomicPrefixEmbeddingModel.document(embeddingModel);
        this.contentIngestor = document == null ? null : EmbeddingStoreIngestor.builder()
                .documentTransformer(TenantMetadataTransformer.forContentEmbedding())
                .embeddingModel(document)
                .embeddingStore(contentStore)
                .build();
        this.chunkIngestor = EmbeddingStoreIngestor.builder()
                .documentTransformer(TenantMetadataTransformer.forDocumentChunks())
                .documentSplitter(new ParentChildDocumentSplitter(chunkStore))
                .embeddingModel(new LenientEmbeddingModel(document))
                .embeddingStore(chunkStore)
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
        contentIngestor.ingest(TenantMetadataTransformer.document(tenantId, type.name(), contentId, text));
    }

    /** Splits, embeds (leniently) and stores the chunks of one content unit. */
    public void ingestChunks(long tenantId, ContentType type, long contentId, String text) {
        chunkIngestor.ingest(TenantMetadataTransformer.document(tenantId, type.name(), contentId, text));
    }
}
