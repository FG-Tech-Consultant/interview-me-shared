package com.interviewme.common.dto.ai;

/**
 * Simple LLM response DTO. Wave 39 — split input/output token counts so callers
 * can do per-user budget enforcement without re-deriving the split.
 */
public record LlmResponse(
    String content,
    int inputTokens,
    int outputTokens,
    int totalTokens,
    long latencyMs
) {
    /** Backward-compat: total only (input=0, output=total). */
    public LlmResponse(String content, int totalTokens, long latencyMs) {
        this(content, 0, totalTokens, totalTokens, latencyMs);
    }
}
