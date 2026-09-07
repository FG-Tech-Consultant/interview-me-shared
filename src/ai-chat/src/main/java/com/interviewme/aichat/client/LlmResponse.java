package com.interviewme.aichat.client;

/**
 * Response from an LLM completion call.
 *
 * <p>Wave 39 / token-metrics MVP: input and output tokens are now tracked separately
 * so platform-wide usage analytics + per-user BYOK budget caps can be enforced
 * without re-deriving the split. {@link #tokensUsed()} is preserved as the legacy
 * total accessor for callers that don't yet care about the split (most analytics-
 * facing services).
 *
 * <p>Prompt-caching gotcha: Anthropic and OpenAI may return
 * {@code cache_creation_input_tokens} / {@code cache_read_input_tokens} as separate
 * fields. For this MVP we sum them into {@code inputTokens} at the client level and
 * note the caveat — fine-grained cache attribution is a follow-up.
 */
public record LlmResponse(
    String content,
    int inputTokens,
    int outputTokens,
    int totalTokens,
    String provider,
    String model,
    long latencyMs
) {
    /**
     * Backward-compatible constructor for callers that only know a total token count
     * (e.g. providers like Ollama that don't always split prompt vs. eval). Stores the
     * total in {@code outputTokens} (so the legacy {@link #tokensUsed()} returns the
     * same number) and zero in {@code inputTokens}.
     */
    public LlmResponse(String content, int tokensUsed, String provider, String model, long latencyMs) {
        this(content, 0, tokensUsed, tokensUsed, provider, model, latencyMs);
    }

    /**
     * Convenience constructor when both input and output are known. Computes total.
     */
    public LlmResponse(String content, int inputTokens, int outputTokens,
                       String provider, String model, long latencyMs) {
        this(content, inputTokens, outputTokens, inputTokens + outputTokens, provider, model, latencyMs);
    }

    /**
     * Legacy total-tokens accessor. Kept so existing callers compile unchanged.
     */
    public int tokensUsed() {
        return totalTokens;
    }
}
