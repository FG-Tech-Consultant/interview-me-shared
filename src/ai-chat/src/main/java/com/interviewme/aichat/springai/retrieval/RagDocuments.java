package com.interviewme.aichat.springai.retrieval;

import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.service.RetrievedDocument;
import org.springframework.ai.document.Document;
import org.springframework.lang.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-020/S-021 — the {@link Document} shape of the two RAG tables: metadata keys,
 * deterministic ids, and the conversions to and from the rows and to {@link RetrievedDocument}
 * (the type {@code RagTrace} records, byte-identical on every branch).
 *
 * <p>Ids: {@code ce:{tenant}:{type}:{contentId}} for a {@code content_embedding} row (the
 * upsert key) and {@code chunk:{dbId}} for a stored {@code document_chunk} row. A chunk that
 * is being ingested has no database id yet; it carries the provisional id
 * {@code chunk:{tenant}:{type}:{contentId}:{chunkIndex}} until the row exists.
 */
public final class RagDocuments {

    // ── metadata keys shared by ingestion, filters and retrieval ──
    public static final String TENANT_ID = "tenant_id";
    public static final String CONTENT_TYPE = "content_type";
    public static final String CONTENT_ID = "content_id";
    public static final String PARENT_CHUNK_ID = "parent_chunk_id";
    public static final String CHUNK_INDEX = "chunk_index";
    public static final String SOURCE = "source";

    // ── retrieval-only metadata ──
    /** Database id of the row. */
    public static final String DB_ID = "db_id";
    /** Retrieval lane: {@link #LANE_LEXICAL} or {@link #LANE_VECTOR}. */
    public static final String LANE = "lane";
    /** 1-based rank inside its lane. */
    public static final String LANE_RANK = "lane_rank";
    public static final String BM25_RANK = "bm25_rank";
    public static final String VECTOR_RANK = "vector_rank";
    /** Parent chunk text, set by parent expansion (the block text when present). */
    public static final String PARENT_TEXT = "parent_text";

    public static final String SOURCE_CONTENT = "content_embedding";
    public static final String SOURCE_CHUNK = "document_chunk";
    public static final String LANE_LEXICAL = "lexical";
    public static final String LANE_VECTOR = "vector";

    private RagDocuments() {
    }

    public static String contentId(long tenantId, ContentType type, long contentId) {
        return "ce:" + tenantId + ":" + type.name() + ":" + contentId;
    }

    public static String chunkId(long dbId) {
        return "chunk:" + dbId;
    }

    public static String provisionalChunkId(long tenantId, ContentType type, long contentId, int chunkIndex) {
        return "chunk:" + tenantId + ":" + type.name() + ":" + contentId + ":" + chunkIndex;
    }

    /** A {@code content_embedding} row as a Document ({@code score} may be null). */
    public static Document fromContent(ContentEmbedding ce, @Nullable Double score) {
        Map<String, Object> md = new HashMap<>();
        md.put(TENANT_ID, ce.getTenantId());
        md.put(CONTENT_TYPE, ce.getContentType().name());
        md.put(CONTENT_ID, ce.getContentId());
        md.put(SOURCE, SOURCE_CONTENT);
        if (ce.getId() != null) md.put(DB_ID, ce.getId());
        return Document.builder()
                .id(contentId(ce.getTenantId(), ce.getContentType(), ce.getContentId()))
                .text(ce.getContentText() == null ? "" : ce.getContentText())
                .metadata(md)
                .score(score)
                .build();
    }

    /** A {@code document_chunk} row as a Document ({@code score} may be null). */
    public static Document fromChunk(DocumentChunk c, @Nullable Double score) {
        Map<String, Object> md = new HashMap<>();
        md.put(TENANT_ID, c.getTenantId());
        md.put(CONTENT_TYPE, c.getContentType().name());
        md.put(CONTENT_ID, c.getContentId());
        md.put(CHUNK_INDEX, c.getChunkIndex());
        md.put(SOURCE, SOURCE_CHUNK);
        md.put(DB_ID, c.getId());
        if (c.getParentChunkId() != null) md.put(PARENT_CHUNK_ID, c.getParentChunkId());
        return Document.builder()
                .id(chunkId(c.getId()))
                .text(c.getChunkText() == null ? "" : c.getChunkText())
                .metadata(md)
                .score(score)
                .build();
    }

    /** Copy of {@code d} with extra metadata. */
    public static Document with(Document d, Map<String, Object> extra) {
        Map<String, Object> md = new HashMap<>(d.getMetadata());
        md.putAll(extra);
        return Document.builder().id(d.getId()).text(d.getText()).metadata(md).score(d.getScore()).build();
    }

    /** Copy of {@code d} without the given metadata keys. */
    public static Document without(Document d, String... keys) {
        Map<String, Object> md = new HashMap<>(d.getMetadata());
        for (String k : keys) md.remove(k);
        return Document.builder().id(d.getId()).text(d.getText()).metadata(md).score(d.getScore()).build();
    }

    public static String type(Document d) {
        return String.valueOf(d.getMetadata().get(CONTENT_TYPE));
    }

    @Nullable
    public static Long longMeta(Document d, String key) {
        return d.getMetadata().get(key) instanceof Number n ? n.longValue() : null;
    }

    @Nullable
    public static Integer intMeta(Document d, String key) {
        return d.getMetadata().get(key) instanceof Number n ? n.intValue() : null;
    }

    /** Source-document key used for dedup: {@code TYPE:contentId}. */
    public static String sourceKey(Document d) {
        return type(d) + ":" + longMeta(d, CONTENT_ID);
    }

    /** The block text: the parent's text when expanded, else the document's own text. */
    public static String contextText(Document d) {
        Object parent = d.getMetadata().get(PARENT_TEXT);
        return parent instanceof String s ? s : d.getText();
    }

    /** Same values (and RRF score, k=60) {@code HybridRetrievalService} gave the trace on main. */
    public static RetrievedDocument toRetrieved(Document d) {
        RetrievedDocument r = RetrievedDocument.of(d.getText(), type(d), longMeta(d, CONTENT_ID),
                longMeta(d, PARENT_CHUNK_ID));
        Object parent = d.getMetadata().get(PARENT_TEXT);
        if (parent instanceof String s) r.setParentText(s);
        Integer bm25 = intMeta(d, BM25_RANK);
        Integer vector = intMeta(d, VECTOR_RANK);
        if (bm25 != null) r.addBm25Rank(bm25);
        if (vector != null) r.addVectorRank(vector);
        if (bm25 != null || vector != null) r.computeRrfScore(RrfDocumentJoiner.RRF_K);
        return r;
    }

    public static List<RetrievedDocument> toRetrieved(List<Document> docs) {
        List<RetrievedDocument> out = new ArrayList<>(docs.size());
        for (Document d : docs) out.add(toRetrieved(d));
        return out;
    }

    /** Lane hits as main recorded them for the trace (no ranks). */
    public static List<RetrievedDocument> toLaneHits(List<Document> docs) {
        List<RetrievedDocument> out = new ArrayList<>(docs.size());
        for (Document d : docs) {
            out.add(RetrievedDocument.of(d.getText(), type(d), longMeta(d, CONTENT_ID), longMeta(d, PARENT_CHUNK_ID)));
        }
        return out;
    }
}
