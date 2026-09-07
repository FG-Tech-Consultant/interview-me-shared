package com.interviewme.aichat.dto.telemetry;

import java.math.BigDecimal;

/**
 * Spec 049 — period-wide rollup across every LLM call, conversational or not.
 *
 * <p>{@code unpricedEvents} is surfaced deliberately: those calls contributed tokens
 * but zero cost (no price-table entry), so a non-zero value means
 * {@code estCostUsd} understates reality and the UI must say so.
 */
public record TelemetryTotals(
    long events,
    long conversations,
    long users,
    long inputTokens,
    long outputTokens,
    long totalTokens,
    BigDecimal estCostUsd,
    double avgLatencyMs,
    long unpricedEvents
) {
    public static TelemetryTotals empty() {
        return new TelemetryTotals(0, 0, 0, 0, 0, 0, BigDecimal.ZERO, 0d, 0);
    }
}
