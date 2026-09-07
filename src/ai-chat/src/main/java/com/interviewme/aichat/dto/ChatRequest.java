package com.interviewme.aichat.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

public record ChatRequest(
    /**
     * Min 4 — the 2026-09-05 talk showed 1–3 char probes ("Não", "Abc") each
     * cost a full RAG + LLM round-trip (~44k input tokens, 6s) for a canned
     * refusal. The UI mirrors this limit; the API is the source of truth.
     */
    @NotBlank @Size(min = 4, max = 500) String message,
    UUID sessionToken,
    String visitorToken,
    /** Spec 042 — optional retrieval strategy name (test mode). Unknown/blank → default pipeline. */
    @Size(max = 40) String ragStrategy,
    /**
     * Spec 043 — when true, the response carries the full {@code ragTrace} for
     * the test-mode console. Independent of {@code ragStrategy} so the DEFAULT
     * production pipeline can also be inspected. The audit is written regardless.
     */
    boolean debug,
    /**
     * Spec 043 — when true, the turn is answered with NO prior conversation
     * history (only the current question). Lets the test-mode console compare
     * strategies on the same question without cross-contamination.
     */
    boolean freshContext,
    /**
     * Spec 045 — test-mode only: guardrail block keys to OMIT from the system
     * prompt (scope, blockedTopics, personalData, offTopic, antiInjection,
     * contextOnly, noMarkdown). Honored ONLY on a test-mode request (debug or
     * ragStrategy present); ignored on the visitor path so guardrails can never
     * be stripped in production. Null/empty → all guardrails applied (today's behavior).
     */
    @Size(max = 20) List<String> disabledGuardrails,
    /**
     * Spec 046 — test-mode only: force HyDE ON for this turn even though it is
     * disabled by default (ai.rag.hyde-enabled=false). Honored ONLY on a
     * test-mode request; ignored on the visitor path.
     */
    boolean enableHyde,
    /** Spec 047 — test-mode: run the re-ranker on the default answer model (to compare quality). */
    boolean rerankFull,
    /** Spec 047 — test-mode: skip contextual compression (raw context → answer LLM). */
    boolean disableCompression,
    /**
     * Test-mode only: an extra guardrail block appended to the END of the
     * system prompt (after the final scope check), so candidate rule texts can
     * be A/B'd against the real pipeline WITHOUT a rebuild. Honored ONLY on a
     * test-mode request (debug or ragStrategy present); ignored on the visitor
     * path — a visitor can never inject prompt text through this field.
     */
    @Size(max = 4000) String experimentalGuardrail
) {
    /** Backwards-compat constructor — existing call sites without a strategy. */
    public ChatRequest(String message, UUID sessionToken, String visitorToken) {
        this(message, sessionToken, visitorToken, null, false, false, null, false, false, false, null);
    }

    /** Spec 042 compat constructor — strategy without the debug flag. */
    public ChatRequest(String message, UUID sessionToken, String visitorToken, String ragStrategy) {
        this(message, sessionToken, visitorToken, ragStrategy, false, false, null, false, false, false, null);
    }

    /** Spec 043 pre-freshContext compat constructor. */
    public ChatRequest(String message, UUID sessionToken, String visitorToken, String ragStrategy, boolean debug) {
        this(message, sessionToken, visitorToken, ragStrategy, debug, false, null, false, false, false, null);
    }

    /** Spec 044 pre-guardrails compat constructor. */
    public ChatRequest(String message, UUID sessionToken, String visitorToken, String ragStrategy,
                       boolean debug, boolean freshContext) {
        this(message, sessionToken, visitorToken, ragStrategy, debug, freshContext, null, false, false, false, null);
    }

    /** Spec 045 pre-enableHyde compat constructor. */
    public ChatRequest(String message, UUID sessionToken, String visitorToken, String ragStrategy,
                       boolean debug, boolean freshContext, List<String> disabledGuardrails) {
        this(message, sessionToken, visitorToken, ragStrategy, debug, freshContext, disabledGuardrails, false, false, false, null);
    }

    /** Spec 046 pre-rerankFull/disableCompression compat constructor. */
    public ChatRequest(String message, UUID sessionToken, String visitorToken, String ragStrategy,
                       boolean debug, boolean freshContext, List<String> disabledGuardrails, boolean enableHyde) {
        this(message, sessionToken, visitorToken, ragStrategy, debug, freshContext, disabledGuardrails, enableHyde, false, false, null);
    }
}
