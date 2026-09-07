package com.interviewme.byok.dto;

/**
 * Result of a BYOK test-connection probe. {@code ok=true} means the
 * provider returned a valid completion. {@code error} is one of
 * {@code INVALID_API_KEY | PROVIDER_UNREACHABLE | MODEL_NOT_FOUND |
 * RATE_LIMITED | UNKNOWN} when {@code ok=false}.
 */
public record TestConnectionResponse(
    boolean ok,
    Long latencyMs,
    String sample,
    String error
) {
    public static TestConnectionResponse success(long latencyMs, String sample) {
        return new TestConnectionResponse(true, latencyMs, sample, null);
    }

    public static TestConnectionResponse failure(String errorCode) {
        return new TestConnectionResponse(false, null, null, errorCode);
    }
}
