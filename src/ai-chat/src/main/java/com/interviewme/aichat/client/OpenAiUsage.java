package com.interviewme.aichat.client;

import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Token-count normalisation for OpenAI-protocol providers. The claude-proxy bridge reports
 * implausible prompt-token counts (2 for an 800-char prompt, or cache-inflated tens of
 * thousands), so an implausible figure is replaced with a chars/4 estimate of the prompt.
 *
 * <p>Spec 053 S-008 — public on this branch, with a Spring AI overload
 * {@link #normalise(Usage, Prompt)} used by {@code UsageTrackingAdvisor}. Both entry points
 * share one algorithm.
 */
public final class OpenAiUsage {

    private static final double CHARS_PER_TOKEN = 4.0;

    private OpenAiUsage() {}

    /**
     * Spec 053 S-008 — the Spring AI overload. {@code usage} is the provider-reported
     * {@link Usage} (null or empty when the provider sent none); {@code prompt} is the
     * exact prompt that was sent (system + history), whose text is the estimate's input.
     */
    public static Tokens normalise(Usage usage, Prompt prompt) {
        Map<String, Object> raw = null;
        if (usage != null) {
            raw = new LinkedHashMap<>();
            raw.put("prompt_tokens", usage.getPromptTokens() != null ? usage.getPromptTokens() : 0);
            raw.put("completion_tokens", usage.getCompletionTokens() != null ? usage.getCompletionTokens() : 0);
            raw.put("total_tokens", usage.getTotalTokens() != null ? usage.getTotalTokens() : 0);
        }
        List<Map<String, String>> messages = new ArrayList<>();
        if (prompt != null) {
            for (Message m : prompt.getInstructions()) {
                Map<String, String> entry = new LinkedHashMap<>();
                entry.put("role", m.getMessageType().getValue());
                entry.put("content", m.getText());
                messages.add(entry);
            }
        }
        return from(raw, messages);
    }

    static Tokens from(Map<String, Object> usage, List<Map<String, String>> messages) {
        int promptTokens = 0;
        int completionTokens = 0;
        int totalTokens = 0;
        if (usage != null) {
            promptTokens = usage.get("prompt_tokens") instanceof Number n ? n.intValue() : 0;
            completionTokens = usage.get("completion_tokens") instanceof Number n ? n.intValue() : 0;
            totalTokens = usage.get("total_tokens") instanceof Number n ? n.intValue() : (promptTokens + completionTokens);
            if (promptTokens == 0 && completionTokens == 0 && totalTokens > 0) {
                completionTokens = totalTokens;
            }
        }

        int estimatedPromptTokens = estimatePromptTokens(messages);
        boolean normalizedPrompt = estimatedPromptTokens > 0 && isImplausible(promptTokens, estimatedPromptTokens);
        if (normalizedPrompt) {
            promptTokens = estimatedPromptTokens;
        }

        totalTokens = normalizedPrompt
            ? promptTokens + completionTokens
            : Math.max(totalTokens, promptTokens + completionTokens);
        return new Tokens(promptTokens, completionTokens, totalTokens);
    }

    private static int estimatePromptTokens(List<Map<String, String>> messages) {
        if (messages == null || messages.isEmpty()) {
            return 0;
        }
        int chars = 0;
        for (Map<String, String> message : messages) {
            if (message == null) {
                continue;
            }
            String content = message.get("content");
            if (content != null && !content.isBlank()) {
                chars += content.length();
            }
        }
        return chars == 0 ? 0 : (int) Math.ceil(chars / CHARS_PER_TOKEN);
    }

    private static boolean isImplausible(int reported, int estimated) {
        return reported < (estimated / 2) || reported > (estimated * 10);
    }

    public record Tokens(int promptTokens, int completionTokens, int totalTokens) {}
}
