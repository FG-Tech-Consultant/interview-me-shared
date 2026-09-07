package com.interviewme.aichat.client;

/**
 * Wraps both the LLM request that was sent and the response that was received,
 * enabling audit logging of the full prompt/messages sent to the LLM provider.
 *
 * <p>{@code source} discriminates between platform-default routing and per-user
 * BYOK routing for cost-tracking / audit (spec 016). When absent, callers should
 * default to {@link LlmSource#PLATFORM_PROXY} for backward compatibility.
 */
public record LlmCompletionResult(
    LlmRequest request,
    LlmResponse response,
    LlmSource source
) {
    public LlmCompletionResult(LlmRequest request, LlmResponse response) {
        this(request, response, LlmSource.PLATFORM_PROXY);
    }
}
