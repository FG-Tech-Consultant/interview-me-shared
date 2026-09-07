package com.interviewme.aichat.exception;

import lombok.Getter;

/**
 * Wave 28 / spec 020 Phase 2 (PM #7 Layer 3) — thrown when a public
 * chat session has consumed more LLM tokens within its 24h rolling
 * window than the configured cap allows. Mapped to 429 + JSON
 * {@code code: "chat_token_cap_exceeded"} by the global handler.
 *
 * <p>This is distinct from {@link ChatRateLimitException} (per-minute
 * RPM cap on the conversational pace) — that one fires from "you sent
 * 6 messages in 60 seconds"; this one fires from "you've burned 10k
 * tokens in 24h". Both share the 429 status because that's the right
 * RFC code, but the {@code code} field discriminates so frontend can
 * surface the right toast.
 *
 * <p>{@code retryAfterSeconds} reports how long until the rolling
 * window expires and the cap resets — the front-end can render a
 * "come back in N hours" hint instead of an immediate retry.
 */
@Getter
public class ChatSessionTokenCapExceededException extends RuntimeException {

    private final int retryAfterSeconds;
    private final int tokensConsumed;
    private final int tokensCap;

    public ChatSessionTokenCapExceededException(
            String message,
            int retryAfterSeconds,
            int tokensConsumed,
            int tokensCap) {
        super(message);
        this.retryAfterSeconds = retryAfterSeconds;
        this.tokensConsumed = tokensConsumed;
        this.tokensCap = tokensCap;
    }
}
