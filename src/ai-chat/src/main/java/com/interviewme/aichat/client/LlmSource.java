package com.interviewme.aichat.client;

/**
 * Discriminator for LLM completion routing — which key/budget paid for
 * the call. Persisted to {@code chat_message.llm_source} for audit /
 * forensic queries (Wave 24 / Spec 016).
 */
public enum LlmSource {
    /** Default: routed through platform-configured proxy/clients, billed via coin wallet. */
    PLATFORM_PROXY,

    /** Routed through the calling user's BYOK provider, billed by the user's provider directly. */
    BYOK_USER
}
