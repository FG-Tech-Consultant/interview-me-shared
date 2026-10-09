package com.interviewme.aichat.lc4j.retrieval;

import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.service.RetrievedDocument;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.rag.content.Content;

/**
 * Spec 053 L-020/L-021 — the one place that maps rows of {@code content_embedding} /
 * {@code document_chunk} to LangChain4j {@link TextSegment}s and back.
 *
 * <p>Every lane (lexical and vector) builds its segments here, so the same row always yields an
 * EQUAL segment (same text, same metadata). LangChain4j's {@code ReciprocalRankFuser} keys on
 * {@code Content} equality, which is segment equality, so equal segments are what make a row
 * found by two lanes fuse into one entry (main keyed RRF on {@code chunk:id} / {@code ce:id}).
 *
 * <p>Metadata keys: {@link #TENANT_ID}, {@link #CONTENT_TYPE}, {@link #CONTENT_ID},
 * {@link #PARENT_CHUNK_ID}, {@link #CHUNK_INDEX}, {@link #SOURCE} and the deterministic {@link #ID}
 * ({@code ce:{tenant}:{type}:{contentId}} / {@code chunk:{dbId}}).
 */
public final class RagSegments {

    public static final String ID = "id";
    public static final String TENANT_ID = "tenant_id";
    public static final String CONTENT_TYPE = "content_type";
    public static final String CONTENT_ID = "content_id";
    public static final String PARENT_CHUNK_ID = "parent_chunk_id";
    public static final String CHUNK_INDEX = "chunk_index";
    public static final String SOURCE = "source";
    /** Set by {@link ParentExpansion} only: the parent chunk's text (used as the context text). */
    public static final String PARENT_TEXT = "parent_text";

    public static final String SOURCE_CONTENT_EMBEDDING = "content_embedding";
    public static final String SOURCE_DOCUMENT_CHUNK = "document_chunk";

    private RagSegments() {
    }

    /** Deterministic id of a {@code content_embedding} row (its unique upsert key). */
    public static String contentEmbeddingId(Long tenantId, String contentType, Long contentId) {
        return "ce:" + tenantId + ":" + contentType + ":" + contentId;
    }

    /** Deterministic id of a {@code document_chunk} row. */
    public static String chunkId(Long chunkId) {
        return "chunk:" + chunkId;
    }

    public static Metadata contentEmbeddingMetadata(Long tenantId, String contentType, Long contentId) {
        Metadata m = new Metadata();
        m.put(ID, contentEmbeddingId(tenantId, contentType, contentId));
        m.put(SOURCE, SOURCE_CONTENT_EMBEDDING);
        putIfPresent(m, TENANT_ID, tenantId);
        if (contentType != null) m.put(CONTENT_TYPE, contentType);
        putIfPresent(m, CONTENT_ID, contentId);
        return m;
    }

    public static TextSegment fromContentEmbedding(ContentEmbedding ce) {
        return TextSegment.from(ce.getContentText(),
                contentEmbeddingMetadata(ce.getTenantId(), typeName(ce.getContentType()), ce.getContentId()));
    }

    /** Row shape of {@code DocumentChunkRepository.findContentEmbeddingByBm25}: id, tenant_id, content_type, content_id, content_text. */
    public static TextSegment fromContentEmbeddingRow(Object[] row) {
        Long tenantId = ((Number) row[1]).longValue();
        String type = (String) row[2];
        Long contentId = ((Number) row[3]).longValue();
        return TextSegment.from((String) row[4], contentEmbeddingMetadata(tenantId, type, contentId));
    }

    public static TextSegment fromChunk(DocumentChunk c) {
        Metadata m = new Metadata();
        m.put(ID, chunkId(c.getId()));
        m.put(SOURCE, SOURCE_DOCUMENT_CHUNK);
        putIfPresent(m, TENANT_ID, c.getTenantId());
        if (c.getContentType() != null) m.put(CONTENT_TYPE, c.getContentType().name());
        putIfPresent(m, CONTENT_ID, c.getContentId());
        putIfPresent(m, PARENT_CHUNK_ID, c.getParentChunkId());
        m.put(CHUNK_INDEX, c.getChunkIndex());
        return TextSegment.from(c.getChunkText(), m);
    }

    /** Same segment with the parent's text attached (context text = parent text). */
    public static TextSegment withParentText(TextSegment s, String parentText) {
        Metadata m = s.metadata().copy();
        m.put(PARENT_TEXT, parentText);
        return TextSegment.from(s.text(), m);
    }

    public static String id(TextSegment s) {
        return s.metadata().getString(ID);
    }

    public static String contentType(TextSegment s) {
        return s.metadata().getString(CONTENT_TYPE);
    }

    public static Long contentId(TextSegment s) {
        return s.metadata().getLong(CONTENT_ID);
    }

    public static Long parentChunkId(TextSegment s) {
        return s.metadata().getLong(PARENT_CHUNK_ID);
    }

    /** Source document key ({@code TYPE:contentId}) — main's dedup key. */
    public static String sourceKey(TextSegment s) {
        return contentType(s) + ":" + contentId(s);
    }

    /** Parent text when expanded, else the segment's own text (main's {@code getContextText()}). */
    public static String contextText(TextSegment s) {
        String parent = s.metadata().getString(PARENT_TEXT);
        return parent != null ? parent : s.text();
    }

    public static RetrievedDocument toRetrievedDocument(TextSegment s) {
        RetrievedDocument d = RetrievedDocument.of(s.text(), contentType(s), contentId(s), parentChunkId(s));
        String parent = s.metadata().getString(PARENT_TEXT);
        if (parent != null) d.setParentText(parent);
        return d;
    }

    public static RetrievedDocument toRetrievedDocument(Content c) {
        return toRetrievedDocument(c.textSegment());
    }

    private static String typeName(ContentType t) {
        return t == null ? null : t.name();
    }

    private static void putIfPresent(Metadata m, String key, Long value) {
        if (value != null) m.put(key, value.longValue());
    }
}
