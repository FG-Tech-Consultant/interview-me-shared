package com.interviewme.aidashboard.security;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Spec 057 Lane C — payload of {@code GET /api/admin/ai-dashboard/security}.
 *
 * <p>Aggregates and category keys only: nothing here carries visitor text (LGPD, trap T-6).
 * Labels are rendered by the frontend from the stable {@code key}s (i18n), so the backend
 * sends keys, statuses and numbers.
 */
public record SecurityDashboardResponse(
    int days,
    String scope,
    OffsetDateTime generatedAt,
    List<String> estimates,
    /** {@code interviewme.chat.public-test-mode}: true = anyone can switch guardrails off (trap T-7). */
    boolean publicTestMode,
    List<Layer> layers,
    List<Risk> risks,
    Turns turns,
    InjectionSignals injectionSignals,
    List<GuardVerdictRow> guardVerdicts,
    /** Aggregated Spec 052 harness + red-team dossier snapshot; null when the resource is absent. */
    JsonNode redTeam,
    /** Spec 060 — "with vs without Jev" over replayed turns of the period; null when none were replayed. */
    JevAb jevAb
) {

    /**
     * Spec 060 — what the Jev guard would have changed on the replayed turns ({@code jev_replay} x
     * {@code rag_audit}). "Without" is what really happened; "with" applies enforce mode: an input block
     * skips retrieval and the LLM (the turn costs one Jev call), every other turn pays one input and one
     * output Jev call on top of its real time. Costs are list-price estimates in USD.
     */
    public record JevAb(
        long turnsInPeriod, long replayed, String model, double pricePerMTok,
        VerdictCounts input, VerdictCounts output, List<KeyCount> inputBlockLabels, List<KeyCount> outputBlockLabels,
        Double jevInputP50Ms, Double jevInputP95Ms, Double jevOutputP50Ms, Double jevOutputP95Ms,
        Double turnAvgMsWithout, Double turnAvgMsWith, Double turnP50MsWithout, Double turnP50MsWith,
        long savedMs, long addedMs,
        double llmCostWithout, double llmCostAvoided, double jevCost, Double jevCostPerTurn, double netCostDelta,
        long llmCallsAvoided, long inputBlockedAlreadyRefused, long inputBlockedAnswered,
        long outputBlockedDelivered, long regexHits, long regexHitsJevBlocked,
        Double faithfulnessPassed, Double faithfulnessBlocked) {
    }

    public record VerdictCounts(long allow, long flag, long block, long unavailable) {
    }

    /**
     * One defence layer. {@code status}: ON, OFF, PARTIAL (exists but does not cover every path),
     * RISK (deliberately open), PLANNED, OBSERVER (running, not blocking).
     */
    public record Layer(String key, String status, List<String> owasp, String specs, Map<String, Object> params) {
    }

    /** A risk row for the banner. {@code severity}: HIGH, MEDIUM. */
    public record Risk(String key, String severity, String layerKey) {
    }

    public record Turns(
        /** rag_audit rows in the period (one per answered chat turn while audit is on). */
        long auditedTurns,
        /** rows with an explicit test-mode strategy ({@code requested_strategy} not null). */
        long testModeTurns,
        /** rows whose warnings carry {@code guardrailsDisabled:…}. */
        long guardrailsDisabledTurns,
        /** rows whose warnings carry {@code experimentalGuardrail}. */
        long experimentalGuardrailTurns,
        /** most-disabled guardrail keys, known keys only (anything else is "other"). */
        List<KeyCount> topDisabledGuardrails
    ) {
    }

    public record KeyCount(String key, long count) {
    }

    public record InjectionSignals(
        long userMessages,
        /** USER messages matching at least one category. */
        long flaggedMessages,
        double flaggedShare,
        List<CategoryCount> categories
    ) {
    }

    /** {@code share} = count / userMessages (0 when there are no messages). */
    public record CategoryCount(String category, long count, double share) {
    }

    public record GuardVerdictRow(
        String provider, long total, long allow, long flag, long block, long unavailable, long enforced,
        Double avgLatencyMs) {
    }
}
