package com.interviewme.common.dto.ai;

/**
 * Simple LLM response DTO. Wave 39 — split input/output token counts so callers
 * can do per-user budget enforcement without re-deriving the split.
 *
 * <p>Spec 053 S-063 — no production code uses this on {@code impl/spring-ai} any more (the
 * LinkedIn callers use {@code LinkedInChatCalls}, and the sboot {@code LlmClientAdapter} is
 * gone). It stays only because {@code integration/AbstractIntegrationTest} still declares an
 * {@code LlmClient} bean; S-WP-INTEG deletes this package together with that bean.
 */
@Deprecated(forRemoval = true)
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
