package com.interviewme.aichat.dto.telemetry;

import java.math.BigDecimal;

/**
 * Spec 049 — the distribution of cost and consumption <b>per conversation</b>
 * (one {@code chat_session} = one interview) and <b>per question</b>.
 *
 * <p>Per-question figures are weighted means — Σtokens / Σquestions across the whole
 * period — not the average of per-conversation ratios. Averaging ratios would let a
 * one-question conversation weigh as much as a forty-question one and quietly bias
 * the number toward short sessions.
 */
public record ConversationStats(
    long conversations,

    double avgTokens,
    long minTokens,
    long maxTokens,
    double medianTokens,
    double p95Tokens,
    double avgInputTokens,
    double avgOutputTokens,

    BigDecimal avgCostUsd,
    BigDecimal minCostUsd,
    BigDecimal maxCostUsd,
    BigDecimal medianCostUsd,
    BigDecimal p95CostUsd,

    double avgQuestions,
    long maxQuestions,
    double avgEventsPerConversation,

    double avgTokensPerQuestion,
    double avgInputTokensPerQuestion,
    double avgOutputTokensPerQuestion,
    BigDecimal avgCostPerQuestion
) {
    public static ConversationStats empty() {
        return new ConversationStats(0,
            0d, 0L, 0L, 0d, 0d, 0d, 0d,
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
            0d, 0L, 0d,
            0d, 0d, 0d, BigDecimal.ZERO);
    }
}
