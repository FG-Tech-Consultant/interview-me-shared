package com.interviewme.aichat.lc4j.ingestion;

import com.interviewme.aichat.lc4j.retrieval.RagSegments;
import dev.langchain4j.data.document.Document;
import dev.langchain4j.data.document.DocumentTransformer;
import dev.langchain4j.data.document.Metadata;

/**
 * Spec 053 L-021 (C6) — normalises a content unit's metadata before it is split / embedded:
 * {@code tenant_id}, {@code content_type} and {@code content_id} are required (a document without a
 * tenant can never be stored), {@code source} names the target table, and content_embedding
 * documents get their deterministic {@code id} ({@code ce:{tenant}:{type}:{contentId}}). Chunk ids
 * ({@code chunk:{dbId}}) only exist after the insert and are returned by the store.
 */
public final class TenantMetadataTransformer implements DocumentTransformer {

    private final String source;

    private TenantMetadataTransformer(String source) {
        this.source = source;
    }

    public static TenantMetadataTransformer forContentEmbedding() {
        return new TenantMetadataTransformer(RagSegments.SOURCE_CONTENT_EMBEDDING);
    }

    public static TenantMetadataTransformer forDocumentChunks() {
        return new TenantMetadataTransformer(RagSegments.SOURCE_DOCUMENT_CHUNK);
    }

    /** The raw facts of a content unit, as a document. */
    public static Document document(long tenantId, String contentType, long contentId, String text) {
        Metadata m = new Metadata();
        m.put(RagSegments.TENANT_ID, tenantId);
        m.put(RagSegments.CONTENT_TYPE, contentType);
        m.put(RagSegments.CONTENT_ID, contentId);
        return Document.from(text, m);
    }

    @Override
    public Document transform(Document document) {
        Metadata in = document.metadata();
        Long tenantId = in.getLong(RagSegments.TENANT_ID);
        String type = in.getString(RagSegments.CONTENT_TYPE);
        Long contentId = in.getLong(RagSegments.CONTENT_ID);
        if (tenantId == null || type == null || contentId == null) {
            throw new IllegalArgumentException("ingestion requires tenant_id, content_type and content_id metadata");
        }
        Metadata m = in.copy();
        m.put(RagSegments.SOURCE, source);
        if (RagSegments.SOURCE_CONTENT_EMBEDDING.equals(source)) {
            m.put(RagSegments.ID, RagSegments.contentEmbeddingId(tenantId, type, contentId));
        }
        return Document.from(document.text(), m);
    }
}
