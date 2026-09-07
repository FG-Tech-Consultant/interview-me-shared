package com.interviewme.aichat.event;

import com.interviewme.aichat.resilience.LlmErrorCategory;

import java.time.Instant;

/**
 * Spec 048 — published by the router on every provider call failure, and once
 * more with {@code terminal=true} when ALL candidates failed for a request.
 * The backend module listens and decides whether to email the admin
 * (threshold + cooldown live in the listener, not here).
 */
public record LlmProviderFailureEvent(
        String provider,
        String model,
        LlmErrorCategory category,
        String errorMessage,
        boolean terminal,
        Instant occurredAt
) {
    public static LlmProviderFailureEvent of(String provider, String model,
                                             LlmErrorCategory category, String errorMessage,
                                             boolean terminal) {
        return new LlmProviderFailureEvent(provider, model, category, errorMessage, terminal, Instant.now());
    }
}
