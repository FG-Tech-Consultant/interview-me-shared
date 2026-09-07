package com.interviewme.aichat.dto.telemetry;

import java.math.BigDecimal;

/**
 * Spec 049 — one row of a GROUP BY breakdown. {@code key} is whichever dimension
 * was grouped: request kind, model, provider, source or session kind.
 */
public record BreakdownRow(
    String key,
    long events,
    long conversations,
    long inputTokens,
    long outputTokens,
    long totalTokens,
    BigDecimal costUsd,
    double avgTokensPerEvent,
    double avgLatencyMs
) {
}
