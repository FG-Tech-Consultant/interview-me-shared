package com.interviewme.aichat.springai.byok;

import org.springframework.ai.chat.model.ChatModel;

/**
 * Spec 053 S-010 — a user's BYOK model, ready to call. {@code provider} is the label main's
 * BYOK clients reported ({@code openai}, {@code custom-openai}, {@code claude},
 * {@code gemini}); it lands in {@code llm_usage_event.provider}.
 *
 * <p>{@link #toString()} names provider and model only: the key lives inside the Spring AI
 * API object and must never reach a log line.
 */
public record ByokChatModel(String provider, String model, ChatModel chatModel) {

    @Override
    public String toString() {
        return "ByokChatModel{provider=" + provider + ", model=" + model + "}";
    }
}
