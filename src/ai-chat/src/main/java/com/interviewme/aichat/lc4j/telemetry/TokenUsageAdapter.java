package com.interviewme.aichat.lc4j.telemetry;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.OpenAiUsage;
import com.interviewme.aichat.lc4j.model.LlmMessageMapper;
import dev.langchain4j.model.anthropic.AnthropicTokenUsage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;

/**
 * Spec 053 L-008 (C17) — {@link ChatResponse} → the {@link LlmResponse} that lands in
 * {@code llm_usage_event} and in the audit, with main's per-provider token rules:
 * <ul>
 *   <li><b>OpenAI-compatible platform calls</b> (claude-proxy, extra providers):
 *       {@link OpenAiUsage#normalise(TokenUsage, ChatRequest)} — the bogus-usage fix;</li>
 *   <li><b>Anthropic</b>: prompt-cache creation/read tokens are folded into input, total = in + out
 *       (main's {@code ClaudeLlmClient});</li>
 *   <li><b>everything else</b> (Gemini, Ollama, BYOK OpenAI, the fake): reported figures, a missing
 *       total is in + out, and a total-only report counts as completion.</li>
 * </ul>
 */
public final class TokenUsageAdapter {

    private TokenUsageAdapter() {
    }

    public static LlmResponse toLlmResponse(ChatResponse response, ChatRequest request, boolean openAiNormalise,
                                            String provider, String model, long latencyMs) {
        TokenUsage usage = response == null ? null : response.tokenUsage();
        int in;
        int out;
        int total;
        if (openAiNormalise) {
            OpenAiUsage.Tokens t = OpenAiUsage.normalise(usage, request);
            in = t.promptTokens();
            out = t.completionTokens();
            total = t.totalTokens();
        } else if (usage instanceof AnthropicTokenUsage a) {
            in = nz(a.inputTokenCount()) + nz(a.cacheCreationInputTokens()) + nz(a.cacheReadInputTokens());
            out = nz(a.outputTokenCount());
            total = in + out;
        } else {
            in = usage == null ? 0 : nz(usage.inputTokenCount());
            out = usage == null ? 0 : nz(usage.outputTokenCount());
            total = usage == null ? 0 : nz(usage.totalTokenCount());
            if (total == 0) total = in + out;
            if (in == 0 && out == 0 && total > 0) out = total;
        }
        // Router rule kept from main: a provider-reported total wins, 0 means "unknown".
        if (total == 0) total = in + out;
        return new LlmResponse(LlmMessageMapper.text(response), in, out, total, provider, model, latencyMs);
    }

    private static int nz(Integer v) {
        return v == null ? 0 : v;
    }
}
