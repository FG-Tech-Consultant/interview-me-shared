package com.interviewme.aichat.model;

/**
 * Retrieval strategy for the public profile chat (spec 042). Selected per
 * message by the {@code ?test_mode=true} demo UI so pipeline generations can
 * be compared live. Absent/unknown on the wire → the production default
 * chain in {@code RagService.retrieveContext} (unchanged behavior).
 */
public enum RagStrategy {
    /** Vector-only pgvector top-K — the original pipeline (Feb 2026). */
    SIMPLE,
    /** BM25 + vector fused via RRF, no re-ranking. */
    HYBRID,
    /** Hybrid + LLM re-ranking — the v1.19.0 / spec int-012 pipeline. */
    HYBRID_RERANK,
    /** Hybrid + re-rank + Graph RAG enrichment. */
    HYBRID_GRAPH_RERANK,
    /** Full pipeline: multi-query + HyDE + hybrid + graph + re-rank + compression. */
    ADVANCED_FULL;

    /** Lenient parse: null/blank/unknown → null (caller uses the default pipeline). */
    public static RagStrategy fromString(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return valueOf(value.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
