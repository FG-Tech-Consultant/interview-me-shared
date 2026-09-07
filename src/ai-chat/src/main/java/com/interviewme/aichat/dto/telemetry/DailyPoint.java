package com.interviewme.aichat.dto.telemetry;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Spec 049 — one day of the consumption/cost trend series (UTC days). */
public record DailyPoint(
    LocalDate date,
    long events,
    long conversations,
    long inputTokens,
    long outputTokens,
    long totalTokens,
    BigDecimal costUsd
) {
}
