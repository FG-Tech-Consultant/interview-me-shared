package com.interviewme.aidashboard.costs;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Spec 057 Lane A — payload of {@code GET /api/admin/ai-dashboard/costs}.
 *
 * <p>Every money figure is an API list-price equivalent in USD, never an invoice: chat runs on
 * subscription proxies. {@link #estimates} lists, in plain words, which figures are estimated and why.
 */
public record CostsDashboardResponse(
    int days,
    String scope,
    OffsetDateTime generatedAt,
    List<String> estimates,
    Totals totals,
    List<StrategyRow> byStrategy,
    List<StageRow> byStage,
    List<ModelRow> byModel,
    List<DailyRow> daily
) {

    /**
     * Period totals. {@code messages} = answered chat turns (distinct session + turn index);
     * token and latency averages are per answered turn.
     */
    public record Totals(
        long messages,
        long conversations,
        BigDecimal totalCostUsd,
        BigDecimal avgCostPerConversation,
        double avgMessagesPerConversation,
        double avgInputTokens,
        double avgOutputTokens,
        double avgLatencyMs
    ) {
    }

    /** One RAG strategy ({@code coalesce(requested_strategy, resolved_path)}) over {@code rag_audit}. */
    public record StrategyRow(
        String strategy,
        long turns,
        double sharePct,
        BigDecimal avgCostUsd,
        double avgTotalMs,
        double p90TotalMs,
        double avgInputTokens,
        double avgOutputTokens
    ) {
    }

    /**
     * One pipeline stage from {@code rag_audit.trace->'stageLatencies'}. {@code sharePct} is the
     * stage's part of the summed stage time. {@code costUsd} is null: the trace records cost per
     * turn, not per stage.
     */
    public record StageRow(
        String stage,
        long samples,
        double avgMs,
        double p50Ms,
        double p90Ms,
        double sharePct,
        BigDecimal costUsd
    ) {
    }

    /** One provider + model over {@code llm_usage_event}. {@code estimated} = calibrated, not stored. */
    public record ModelRow(
        String provider,
        String model,
        long calls,
        long inputTokens,
        long outputTokens,
        BigDecimal costUsd,
        boolean estimated
    ) {
    }

    /** One UTC day. Days without traffic are present with zeros so the chart has no gaps. */
    public record DailyRow(LocalDate date, long messages, BigDecimal costUsd) {
    }
}
