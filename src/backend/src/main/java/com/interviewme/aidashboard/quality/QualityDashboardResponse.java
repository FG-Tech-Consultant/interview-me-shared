package com.interviewme.aidashboard.quality;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Spec 057 Lane B — payload of {@code GET /api/admin/ai-dashboard/quality}.
 *
 * <p>Aggregates only: no question, answer or message text ever enters this record (LGPD rule —
 * visitor transcripts stay in the database).
 *
 * @param empty      true when no turn in the window carries a judge score (Trap T-5: PROD today)
 * @param emptyReason machine code for the empty state, null when {@code empty} is false
 * @param harness    the committed Spec 052 snapshot (counts per run and category), null if not bundled
 */
public record QualityDashboardResponse(
    int days,
    String scope,
    OffsetDateTime generatedAt,
    List<String> estimates,
    boolean empty,
    String emptyReason,
    JudgeConfig judgeConfig,
    Coverage coverage,
    MetricSet scores,
    List<StrategyScores> byStrategy,
    List<PromptScores> byPromptHash,
    Refusals refusals,
    JsonNode harness
) {

    public static final String EMPTY_NO_JUDGED_TURNS = "NO_JUDGED_TURNS";

    /**
     * How the deployment is configured to judge live turns, so an empty tab is explainable.
     *
     * @param onlineJudgeEnabled {@code ai.audit.ragas-enabled}
     * @param judgePinned        true when {@code ai.eval.judge-model} or {@code judge-provider} is set;
     *                           false means the judge is whatever the router picks — the generator itself
     * @param samplingRate       {@code ai.eval.sampling-rate}
     */
    /** @param crossFamily Spec 058 — each answer is graded by the other model family (counts as pinned) */
    public record JudgeConfig(boolean onlineJudgeEnabled, boolean judgePinned,
                              String judgeProvider, String judgeModel, double samplingRate,
                              boolean crossFamily) {}

    /** @param judgeModel null = the judge was not pinned (router default, same model as the generator) */
    public record JudgeModelUse(String judgeModel, long turns) {}

    public record Coverage(long turns, long judgedTurns, Double judgedPct, List<JudgeModelUse> judgeModels) {}

    /** One metric over a bucket: mean and 10th percentile of the non-null scores, plus how many there were. */
    public record Metric(Double avg, Double p10, long n) {}

    /**
     * @param claimsSupportedRatio micro-average: sum(claims_supported) / sum(claims_total); {@code p10} is null
     * @param groundedness         legacy pre-Spec-050 axis, no longer written — usually {@code n = 0}
     */
    public record MetricSet(Metric faithfulness, Metric relevance, Metric groundedness,
                            Metric contextPrecision, Metric contextRecall, Metric claimsSupportedRatio) {}

    public record StrategyScores(String strategy, long turns, long judgedTurns, MetricSet scores) {}

    public record PromptScores(String promptHash, long turns, long judgedTurns,
                               OffsetDateTime firstSeen, OffsetDateTime lastSeen, MetricSet scores) {}

    /**
     * @param assistantMessages ASSISTANT rows that were delivered (status != FAILED)
     * @param refusals          delivered ASSISTANT rows matching a refusal marker (heuristic)
     * @param degraded          ASSISTANT rows with status FAILED — the canned "temporarily unable" fallback
     * @param markers           how many marker phrases were matched against
     */
    public record Refusals(long assistantMessages, long refusals, Double refusalRate,
                           long degraded, String method, int markers) {}
}
