package com.interviewme.aichat.service;

/**
 * Spec 043 — cheap token estimator for the final-prompt SEGMENT breakdown
 * (system vs context vs history vs user). Uses the common ~4-chars-per-token
 * heuristic. Authoritative totals always come from the provider-reported
 * {@code inputTokens}; this only apportions that total across segments for the
 * test-mode console and for proxy-sanity fallbacks, so exactness is not required.
 */
public final class TokenEstimator {

    private static final double CHARS_PER_TOKEN = 4.0;

    private TokenEstimator() {}

    /** Rough token count for a single string (0 for null/blank). */
    public static int estimate(String text) {
        if (text == null || text.isBlank()) return 0;
        return (int) Math.ceil(text.length() / CHARS_PER_TOKEN);
    }
}
