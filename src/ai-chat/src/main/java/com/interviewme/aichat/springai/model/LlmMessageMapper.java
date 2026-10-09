package com.interviewme.aichat.springai.model;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.client.OpenAiUsage;
import org.springframework.ai.anthropic.api.AnthropicApi;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Spec 053 S-003 — the one place that converts between the audit types
 * ({@link LlmRequest}, {@link LlmChatMessage}, {@link LlmResponse},
 * {@link LlmCompletionResult}) and Spring AI's {@link Prompt} / {@link Message} /
 * {@link ChatResponse}.
 *
 * <p>The audit types stay the source of truth: {@code rag_audit} and {@code chat_message}
 * serialise the exact {@link LlmRequest} the facade built, so the facade keeps that record
 * and only derives the {@link Prompt} from it.
 */
public final class LlmMessageMapper {

    private LlmMessageMapper() {
    }

    // ── request side ─────────────────────────────────────────────────────────

    /** System prompt first, then the history in order. Same message order main sent on the wire. */
    public static List<Message> toMessages(String systemPrompt, List<LlmChatMessage> history) {
        List<Message> out = new ArrayList<>();
        if (systemPrompt != null) {
            out.add(new SystemMessage(systemPrompt));
        }
        if (history != null) {
            for (LlmChatMessage m : history) {
                out.add(toMessage(m));
            }
        }
        return out;
    }

    public static Message toMessage(LlmChatMessage m) {
        String text = Objects.toString(m.content(), "");
        String role = m.role() == null ? "user" : m.role();
        return switch (role) {
            case "assistant" -> new AssistantMessage(text);
            case "system" -> new SystemMessage(text);
            default -> new UserMessage(text);
        };
    }

    /** Runtime options of one call: model override (null = provider default), max tokens, temperature. */
    public static ChatOptions toOptions(LlmRequest request) {
        return ChatOptions.builder()
                .model(request.modelOverride())
                .maxTokens(request.maxTokens())
                .temperature(request.temperature())
                .build();
    }

    public static Prompt toPrompt(LlmRequest request) {
        return new Prompt(toMessages(request.systemPrompt(), request.messages()), toOptions(request));
    }

    /** The reverse direction, for {@code ChatClient} callers that only hold a {@link Prompt}. */
    public static LlmRequest toLlmRequest(Prompt prompt, int maxTokens, double temperature, String requestKind,
                                          Long userId, Long tenantId) {
        String system = null;
        List<LlmChatMessage> history = new ArrayList<>();
        for (Message m : prompt.getInstructions()) {
            if (system == null && m instanceof SystemMessage && history.isEmpty()) {
                system = m.getText();
            } else {
                history.add(new LlmChatMessage(m.getMessageType().getValue(), m.getText()));
            }
        }
        ChatOptions o = prompt.getOptions();
        String model = o != null ? o.getModel() : null;
        int max = o != null && o.getMaxTokens() != null ? o.getMaxTokens() : maxTokens;
        double temp = o != null && o.getTemperature() != null ? o.getTemperature() : temperature;
        return new LlmRequest(system, history, max, temp, model, requestKind, userId, tenantId);
    }

    // ── response side ────────────────────────────────────────────────────────

    /** Text of the first generation, or null when the provider returned none. */
    public static String text(ChatResponse response) {
        if (response == null) return null;
        Generation g = response.getResult();
        return g == null || g.getOutput() == null ? null : g.getOutput().getText();
    }

    /**
     * Provider-reported token counts, before any proxy normalisation, with main's per-provider
     * rules: Anthropic prompt-cache tokens are folded into the input side, and a total-only
     * report counts as completion tokens.
     */
    public static OpenAiUsage.Tokens rawTokens(Usage usage) {
        if (usage == null) {
            return new OpenAiUsage.Tokens(0, 0, 0);
        }
        int prompt = usage.getPromptTokens() != null ? usage.getPromptTokens() : 0;
        int completion = usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0;
        int total = usage.getTotalTokens() != null ? usage.getTotalTokens() : 0;
        if (usage.getNativeUsage() instanceof AnthropicApi.Usage anthropic) {
            int cache = (anthropic.cacheCreationInputTokens() != null ? anthropic.cacheCreationInputTokens() : 0)
                    + (anthropic.cacheReadInputTokens() != null ? anthropic.cacheReadInputTokens() : 0);
            prompt += cache;
            total = prompt + completion;
        }
        if (total == 0) {
            total = prompt + completion;
        }
        if (prompt == 0 && completion == 0 && total > 0) {
            completion = total;
        }
        return new OpenAiUsage.Tokens(prompt, completion, total);
    }

    /** Builds the audit response. A zero total is recomputed from the parts, as main's router did. */
    public static LlmResponse toLlmResponse(String content, OpenAiUsage.Tokens tokens, String provider, String model,
                                            long latencyMs) {
        int total = tokens.totalTokens() == 0 ? tokens.promptTokens() + tokens.completionTokens() : tokens.totalTokens();
        return new LlmResponse(content, tokens.promptTokens(), tokens.completionTokens(), total, provider, model,
                latencyMs);
    }

    public static LlmCompletionResult toCompletionResult(LlmRequest request, LlmResponse response, LlmSource source) {
        return new LlmCompletionResult(request, response, source);
    }
}
