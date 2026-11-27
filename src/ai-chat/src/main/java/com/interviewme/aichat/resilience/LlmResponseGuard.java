package com.interviewme.aichat.resilience;

import com.interviewme.aichat.exception.LlmErrorResponseException;

import java.util.List;
import java.util.Locale;

/**
 * Spec 053 — rejects provider responses that are errors disguised as content.
 * Applied once in the router, so every client (proxy, OpenAI-compatible, BYOK)
 * and every caller (public chat, job fit, LinkedIn) gets the same check.
 *
 * <p>Signatures come from the Claude CLI result text the proxy forwards verbatim.
 * They are matched at the START of the reply (or as CLI-only phrases), so a real
 * answer that merely mentions an API error is not rejected.</p>
 */
public final class LlmResponseGuard {

    private static final List<String> ERROR_PREFIXES = List.of(
            "api error:",
            "not logged in",
            "invalid api key",
            "claude ai usage limit reached",
            "credit balance is too low",
            "prompt is too long",
            "execution error"
    );

    private static final List<String> ERROR_PHRASES = List.of(
            "claude code can't respond to this message",
            "safeguards flagged this message"
    );

    private LlmResponseGuard() {
    }

    /** Throws {@link LlmErrorResponseException} when {@code content} is empty or a provider error. */
    public static void check(String content) {
        if (content == null || content.isBlank()) {
            throw new LlmErrorResponseException("LLM returned an empty response");
        }
        String head = content.strip().toLowerCase(Locale.ROOT);
        for (String prefix : ERROR_PREFIXES) {
            if (head.startsWith(prefix)) {
                throw new LlmErrorResponseException("LLM returned an error as content: " + abbreviate(content));
            }
        }
        for (String phrase : ERROR_PHRASES) {
            if (head.contains(phrase)) {
                throw new LlmErrorResponseException("LLM returned an error as content: " + abbreviate(content));
            }
        }
    }

    private static String abbreviate(String content) {
        String flat = content.strip().replace('\n', ' ');
        return flat.length() <= 200 ? flat : flat.substring(0, 200) + "…";
    }
}
