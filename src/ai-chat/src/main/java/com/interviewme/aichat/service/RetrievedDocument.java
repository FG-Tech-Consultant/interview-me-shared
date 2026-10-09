package com.interviewme.aichat.service;

import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.DocumentChunk;

/**
 * Represents a retrieved document with RRF fusion scores.
 *
 * <p>Spec 053 C-002: extracted from {@code HybridRetrievalService} so that {@link RagTrace}
 * (byte-identical on every branch) does not depend on the hand-rolled retriever, which the
 * framework branches delete. Factories and rank setters are public so framework adapters in
 * other packages can build instances.
 */
public class RetrievedDocument {
    private final String text;
    private final String contentType;
    private final Long contentId;
    private Long parentChunkId;
    private String parentText;
    private Integer bm25Rank;
    private Integer vectorRank;
    private double rrfScore;

    private RetrievedDocument(String text, String contentType, Long contentId, Long parentChunkId) {
        this.text = text;
        this.contentType = contentType;
        this.contentId = contentId;
        this.parentChunkId = parentChunkId;
    }

    /** Generic factory for framework adapters (Spec 053). */
    public static RetrievedDocument of(String text, String contentType, Long contentId, Long parentChunkId) {
        return new RetrievedDocument(text, contentType, contentId, parentChunkId);
    }

    public static RetrievedDocument fromChunk(DocumentChunk chunk) {
        return new RetrievedDocument(chunk.getChunkText(), chunk.getContentType().name(),
            chunk.getContentId(), chunk.getParentChunkId());
    }

    public static RetrievedDocument fromContentEmbedding(ContentEmbedding ce) {
        return new RetrievedDocument(ce.getContentText(), ce.getContentType().name(),
            ce.getContentId(), null);
    }

    public void addBm25Rank(int rank) { this.bm25Rank = rank; }
    public void addVectorRank(int rank) { this.vectorRank = rank; }

    public void computeRrfScore(int k) {
        double score = 0;
        if (bm25Rank != null) score += 1.0 / (k + bm25Rank);
        if (vectorRank != null) score += 1.0 / (k + vectorRank);
        this.rrfScore = score;
    }

    public String getText() { return text; }
    public String getContentType() { return contentType; }
    public Long getContentId() { return contentId; }
    public Long getParentChunkId() { return parentChunkId; }
    public String getParentText() { return parentText; }
    public void setParentText(String parentText) { this.parentText = parentText; }
    public Integer getBm25Rank() { return bm25Rank; }
    public Integer getVectorRank() { return vectorRank; }
    public double getRrfScore() { return rrfScore; }

    /**
     * Returns the best text for context: parent text if available (broader context),
     * otherwise the chunk/embedding text itself.
     */
    public String getContextText() {
        return parentText != null ? parentText : text;
    }
}
