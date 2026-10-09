package com.interviewme.aichat.springai.model;

import org.springframework.ai.chat.model.ChatModel;

/**
 * Spec 053 S-004 — one platform provider: its Spring AI {@link ChatModel} plus
 * {@link ProviderInfo}. The provider beans are registered as this wrapper type, not as
 * bare {@code ChatModel}s, so that nothing can autowire "the" {@code ChatModel} and bypass
 * the router's gate, failover, fake harness and usage tracking.
 */
public record ProviderChatModel(ProviderInfo info, ChatModel chatModel) {

    public String name() {
        return info.name();
    }
}
