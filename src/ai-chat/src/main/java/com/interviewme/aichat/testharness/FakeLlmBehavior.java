package com.interviewme.aichat.testharness;

import java.util.Locale;

/**
 * Spec 037 — five canonical LLM-failure modes the harness can synthesize on demand.
 *
 * <p>Used as the value held by {@link FakeLlmHolder} (per-request thread-local) and as
 * the parsed enum from the {@code X-Test-Llm-Behavior} HTTP header.
 *
 * <p>When the global flag {@code app.test.llm-fake.enabled=false}, the holder is never
 * populated and this enum is unreachable from any production code path. PROD overhead = 0.
 */
public enum FakeLlmBehavior {
    /** Deterministic happy-path response. Persistence side-effects MUST still fire (v1.61.1 regression catch). */
    OK,
    /** Immediate connection-refused-style error. Router wraps as {@code LlmUnavailableException}. */
    UNAVAILABLE,
    /** Sleep beyond client timeout, then would return ok. Real watchdog (spec 038) trips first. */
    TIMEOUT,
    /** Syntactically valid but semantically unusable JSON payload (wrong shape). */
    GARBAGE,
    /** Sleep configurable {@code slowMs} (clamped {@code [0, 30000]}), then return ok. */
    SLOW;

    /**
     * Parses a header value; returns {@link #OK} for null/blank/unknown values
     * (the filter logs a WARN for unknown values per AC-11).
     */
    public static FakeLlmBehavior fromHeader(String raw) {
        if (raw == null) {
            return OK;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return OK;
        }
        return switch (normalized) {
            case "ok" -> OK;
            case "unavailable" -> UNAVAILABLE;
            case "timeout" -> TIMEOUT;
            case "garbage" -> GARBAGE;
            case "slow" -> SLOW;
            default -> OK;
        };
    }

    /**
     * Returns true when the supplied raw header parses to a known behavior.
     * Used by the filter to decide whether to emit a WARN log.
     */
    public static boolean isKnown(String raw) {
        if (raw == null) {
            return false;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "ok", "unavailable", "timeout", "garbage", "slow" -> true;
            default -> false;
        };
    }
}
