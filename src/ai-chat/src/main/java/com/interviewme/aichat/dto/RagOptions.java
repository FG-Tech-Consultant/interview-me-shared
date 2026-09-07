package com.interviewme.aichat.dto;

/**
 * Spec 046/047 — per-turn RAG pipeline overrides, honored ONLY on a test-mode
 * request (visitor path always uses {@link #defaults()}).
 *
 * @param hydeOverride     force HyDE on (it is off by default)
 * @param rerankOnDefault  run the re-ranker on the DEFAULT answer model instead
 *                         of the fast rerank model (ollama) — to compare quality
 * @param skipCompression  skip the contextual-compression LLM step, sending the
 *                         raw retrieved context straight to the answer LLM
 */
public record RagOptions(
    boolean hydeOverride,
    boolean rerankOnDefault,
    boolean skipCompression
) {
    private static final RagOptions DEFAULTS = new RagOptions(false, false, false);

    public static RagOptions defaults() {
        return DEFAULTS;
    }
}
