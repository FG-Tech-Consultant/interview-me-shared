package com.interviewme.aichat.exception;

/**
 * Thrown when a BYOK call would push the user over the configured monthly
 * token budget ({@code app.byok.monthly-token-cap}). Mapped to HTTP 429 in
 * {@code GlobalExceptionHandler} with body
 * {@code {"error":"BYOK_BUDGET_EXCEEDED","monthlyCap":N,"used":M}}.
 *
 * <p>Lives in ai-chat (not backend) so the central router can throw it
 * before invoking the BYOK provider — keeps the cap enforcement on the
 * write path of usage capture, not in caller-side wrappers.
 */
public class ByokBudgetExceededException extends RuntimeException {
    private final long monthlyCap;
    private final long used;

    public ByokBudgetExceededException(long used, long monthlyCap) {
        super(String.format(
            "BYOK monthly token budget exceeded: used=%d cap=%d", used, monthlyCap));
        this.used = used;
        this.monthlyCap = monthlyCap;
    }

    public long getMonthlyCap() {
        return monthlyCap;
    }

    public long getUsed() {
        return used;
    }
}
