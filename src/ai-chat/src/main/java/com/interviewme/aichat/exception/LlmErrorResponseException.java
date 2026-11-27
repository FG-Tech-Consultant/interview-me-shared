package com.interviewme.aichat.exception;

/**
 * Spec 053 — the provider answered 2xx but the body is an error, not an answer.
 * claude-proxy relays a failed CLI run ({@code is_error: true}) as a normal
 * completion, so "API Error: ... safeguards flagged this message ... Request ID"
 * arrived as {@code choices[0].message.content} and was shown to a visitor.
 * Thrown by {@link com.interviewme.aichat.resilience.LlmResponseGuard} so the
 * router treats it exactly like a transport failure (failover, alert, degraded reply).
 */
public class LlmErrorResponseException extends RuntimeException {

    public LlmErrorResponseException(String message) {
        super(message);
    }
}
