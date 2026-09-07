package com.interviewme.aichat.client;

import java.util.List;
import java.util.Map;

final class OpenAiUsage {

    private static final double CHARS_PER_TOKEN = 4.0;

    private OpenAiUsage() {}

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

    record Tokens(int promptTokens, int completionTokens, int totalTokens) {}
}
