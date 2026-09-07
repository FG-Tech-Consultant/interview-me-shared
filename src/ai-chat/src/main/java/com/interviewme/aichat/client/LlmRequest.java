package com.interviewme.aichat.client;

import java.util.List;

/**
 * Outbound LLM request. Wave 39 — extended with optional audit metadata
 * ({@code requestKind}, {@code userId}, {@code tenantId}) so the central
 * router can persist a {@code llm_usage_event} row keyed to the originating
 * call site without each service re-implementing the persistence dance.
 *
 * <p>All metadata fields are nullable for back-compat with the original
 * 4-/5-arg constructors. New call sites SHOULD pass {@code requestKind}
 * (e.g. {@code "JOB_FIT_CHAT"}, {@code "SALARY_SUGGESTION"}) so the admin
 * usage rollup is meaningful.
 */
public record LlmRequest(
    String systemPrompt,
    List<LlmChatMessage> messages,
    int maxTokens,
    double temperature,
    String modelOverride,
    String requestKind,
    Long userId,
    Long tenantId
) {
    /**
     * Backward-compatible constructor without model override.
     */
    public LlmRequest(String systemPrompt, List<LlmChatMessage> messages, int maxTokens, double temperature) {
        this(systemPrompt, messages, maxTokens, temperature, null, null, null, null);
    }

    /**
     * Backward-compatible constructor with model override but no metadata.
     */
    public LlmRequest(String systemPrompt, List<LlmChatMessage> messages, int maxTokens, double temperature,
                      String modelOverride) {
        this(systemPrompt, messages, maxTokens, temperature, modelOverride, null, null, null);
    }

    /**
     * Returns a copy of this request with the given audit metadata attached.
     * Used by the router when the caller didn't set them at construction.
     */
    public LlmRequest withMetadata(String requestKind, Long userId, Long tenantId) {
        return new LlmRequest(systemPrompt, messages, maxTokens, temperature, modelOverride,
            requestKind, userId, tenantId);
    }
}
