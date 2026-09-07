package com.interviewme.aichat.dto.telemetry;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * Spec 049 — one conversation (interview) rolled up: what it cost, how many
 * questions it had, and which models answered it. Backs the conversations table,
 * the most/least-expensive extremes, and the CSV export.
 */
public record ConversationRow(
    Long sessionId,
    String sessionKind,
    long questions,
    long events,
    long inputTokens,
    long outputTokens,
    long totalTokens,
    BigDecimal costUsd,
    OffsetDateTime firstEventAt,
    OffsetDateTime lastEventAt,
    /** Comma-separated distinct models used across the conversation. */
    String models
) {
}
