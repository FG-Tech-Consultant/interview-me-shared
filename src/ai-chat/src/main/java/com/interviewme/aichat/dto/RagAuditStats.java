package com.interviewme.aichat.dto;

import java.util.List;

/**
 * Spec 043 — per-strategy aggregate statistics over a time window, tenant-scoped.
 * Powers the "which approach is best / cheapest" comparison.
 *
 * <p>Spec 050 adds {@code perPromptHash}: the same aggregates grouped by prompt
 * template revision instead of retrieval strategy. This is what turns the stored
 * RAGAS scores into a decision — before it, quality was a time series with no
 * independent variable, so a regression was visible but never attributable.
 */
public record RagAuditStats(List<StrategyStat> perStrategy, List<PromptStat> perPromptHash) {

    /** Pre-spec-050 arity, kept for call sites that only want the strategy split. */
    public RagAuditStats(List<StrategyStat> perStrategy) {
        this(perStrategy, List.of());
    }

    public record StrategyStat(
        String strategy,
        long count,
        Double avgLatencyMs,
        Double avgInputTokens,
        Double avgOutputTokens,
        Double avgTotalTokens,
        Double avgTotalCost,
        Double avgFaithfulness,
        Double avgRelevance,
        Double avgGroundedness
    ) {}

    /**
     * Aggregates for one prompt revision. {@code firstSeen}/{@code lastSeen} bound the
     * window a revision was live, so two revisions can be compared over the period each
     * actually served rather than over the whole query range.
     */
    public record PromptStat(
        String promptHash,
        long count,
        java.time.OffsetDateTime firstSeen,
        java.time.OffsetDateTime lastSeen,
        Double avgLatencyMs,
        Double avgTotalTokens,
        Double avgTotalCost,
        Double avgFaithfulness,
        Double avgRelevance,
        Double avgGroundedness
    ) {}
}
