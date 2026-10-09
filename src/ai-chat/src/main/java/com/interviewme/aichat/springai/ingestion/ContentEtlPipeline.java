package com.interviewme.aichat.springai.ingestion;

import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.springai.retrieval.ContentEmbeddingVectorStore;
import com.interviewme.aichat.springai.retrieval.DocumentChunkVectorStore;
import com.interviewme.aichat.springai.retrieval.RagDocuments;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-021 (C6) — Spring AI's ETL shape (reader → transformers → writer) for the two
 * RAG tables:
 * <pre>
 *   content unit: Document → TenantMetadataEnricher → ContentEmbeddingVectorStore.add   (upsert)
 *   chunks:       Document → ParentChildTextSplitter → TenantMetadataEnricher
 *                   → parents: DocumentChunkVectorStore.addParent (no embedding, id read back)
 *                   → children: DocumentChunkVectorStore.add (parent_chunk_id = that id)
 * </pre>
 * Rows are written in main's order (each parent, then its children), so the
 * insert-then-requery parent lookup behaves exactly as {@code ChunkingService} did.
 */
@Component
@Slf4j
public class ContentEtlPipeline {

    private final ContentEmbeddingVectorStore contentStore;
    private final DocumentChunkVectorStore chunkStore;
    private final ParentChildTextSplitter splitter = new ParentChildTextSplitter();

    public ContentEtlPipeline(ContentEmbeddingVectorStore contentStore, DocumentChunkVectorStore chunkStore) {
        this.contentStore = contentStore;
        this.chunkStore = chunkStore;
    }

    /** Embeds and upserts one content unit. */
    public void ingestContent(long tenantId, ContentType type, long contentId, String contentText) {
        List<Document> docs = new TenantMetadataEnricher(tenantId, type, contentId)
                .apply(List.of(new Document(contentText == null ? "" : contentText)));
        contentStore.add(docs);
    }

    /** Splits and stores the chunks of one content unit; returns {parents, children} written. */
    public int[] ingestChunks(long tenantId, ContentType type, long contentId, String content) {
        List<Document> chunks = splitter.andThen(new TenantMetadataEnricher(tenantId, type, contentId))
                .apply(List.of(new Document(content)));
        Long currentParentId = null;
        int parents = 0;
        int children = 0;
        for (Document chunk : chunks) {
            Object role = chunk.getMetadata().get(ParentChildTextSplitter.CHUNK_ROLE);
            if (ParentChildTextSplitter.ROLE_PARENT.equals(role)) {
                currentParentId = chunkStore.addParent(chunk);
                parents++;
            } else if (ParentChildTextSplitter.ROLE_CHILD.equals(role)) {
                Document child = currentParentId == null ? chunk
                        : RagDocuments.with(chunk, Map.of(RagDocuments.PARENT_CHUNK_ID, currentParentId));
                chunkStore.add(List.of(child));
                children++;
            } else {
                chunkStore.add(List.of(chunk));
            }
        }
        return new int[]{parents, children};
    }
}
