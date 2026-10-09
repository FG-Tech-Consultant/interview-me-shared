package com.interviewme.aichat.client;

import com.interviewme.aichat.lc4j.model.LlmMessageMapper;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.output.TokenUsage;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Token normalisation for OpenAI-compatible responses. The claude-proxy bridge reports bogus
 * prompt-token counts (a handful of tokens for a long prompt, or a prompt-cache-inflated figure);
 * an implausible prompt count is replaced by a chars/4 estimate of the messages sent.
 *
 * <p>Spec 053 L-008 — public on the LangChain4j branch, with a {@link TokenUsage} /
 * {@link ChatRequest} overload used by the usage listener. Both overloads share one rule set.
 */
public final class OpenAiUsage {

    private static final double CHARS_PER_TOKEN = 4.0;

    private OpenAiUsage() {}

    /** Raw OpenAI {@code usage} map + the wire messages (each with a {@code content}). */
    public static Tokens from(Map<String, Object> usage, List<Map<String, String>> messages) {
        Integer prompt = null;
        Integer completion = null;
        Integer total = null;
        boolean present = usage != null;
        if (present) {
            prompt = usage.get("prompt_tokens") instanceof Number n ? n.intValue() : null;
            completion = usage.get("completion_tokens") instanceof Number n ? n.intValue() : null;
            total = usage.get("total_tokens") instanceof Number n ? n.intValue() : null;
        }
        List<String> contents = new ArrayList<>();
        if (messages != null) {
            for (Map<String, String> message : messages) {
                if (message != null) {
                    contents.add(message.get("content"));
                }
            }
        }
        return normalise(present, prompt, completion, total, contents);
    }

    /** Spec 053 L-008 — the same rule over a LangChain4j {@link TokenUsage} and the request sent. */
    public static Tokens normalise(TokenUsage usage, ChatRequest request) {
        List<String> contents = request == null ? List.of() : LlmMessageMapper.texts(request);
        if (usage == null) {
            return normalise(false, null, null, null, contents);
        }
        return normalise(true, usage.inputTokenCount(), usage.outputTokenCount(), usage.totalTokenCount(), contents);
    }

    private static Tokens normalise(boolean present, Integer reportedPrompt, Integer reportedCompletion,
                                    Integer reportedTotal, List<String> contents) {
        int promptTokens = 0;
        int completionTokens = 0;
        int totalTokens = 0;
        if (present) {
            promptTokens = reportedPrompt != null ? reportedPrompt : 0;
            completionTokens = reportedCompletion != null ? reportedCompletion : 0;
            totalTokens = reportedTotal != null ? reportedTotal : (promptTokens + completionTokens);
            if (promptTokens == 0 && completionTokens == 0 && totalTokens > 0) {
                completionTokens = totalTokens;
            }
        }

        int estimatedPromptTokens = estimatePromptTokens(contents);
        boolean normalizedPrompt = estimatedPromptTokens > 0 && isImplausible(promptTokens, estimatedPromptTokens);
        if (normalizedPrompt) {
            promptTokens = estimatedPromptTokens;
        }

        totalTokens = normalizedPrompt
            ? promptTokens + completionTokens
            : Math.max(totalTokens, promptTokens + completionTokens);
        return new Tokens(promptTokens, completionTokens, totalTokens);
    }

    private static int estimatePromptTokens(List<String> contents) {
        if (contents == null || contents.isEmpty()) {
            return 0;
        }
        int chars = 0;
        for (String content : contents) {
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
