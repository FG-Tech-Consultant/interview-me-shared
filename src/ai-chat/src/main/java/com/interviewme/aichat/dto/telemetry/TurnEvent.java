package com.interviewme.aichat.dto.telemetry;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * Spec 049 — a single LLM call inside a conversation, for the drill-down view.
 * Several rows can share {@code turnIndex} when one question triggered a RAG
 * side-call (HyDE rewrite, rerank) in addition to the answer.
 */
public record TurnEvent(
    Long id,
    Integer turnIndex,
    String requestKind,
    String provider,
    String model,
    String source,
    int inputTokens,
    int outputTokens,
    int totalTokens,
    BigDecimal costUsd,
    Integer latencyMs,
    boolean priced,
    OffsetDateTime createdAt
) {
}
