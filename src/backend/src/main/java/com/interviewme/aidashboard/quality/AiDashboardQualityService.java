package com.interviewme.aidashboard.quality;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.service.LlmTelemetryService;
import com.interviewme.aidashboard.quality.QualityDashboardRepository.Bucket;
import com.interviewme.aidashboard.quality.QualityDashboardResponse.Coverage;
import com.interviewme.aidashboard.quality.QualityDashboardResponse.JudgeConfig;
import com.interviewme.aidashboard.quality.QualityDashboardResponse.JudgeModelUse;
import com.interviewme.aidashboard.quality.QualityDashboardResponse.PromptScores;
import com.interviewme.aidashboard.quality.QualityDashboardResponse.Refusals;
import com.interviewme.aidashboard.quality.QualityDashboardResponse.StrategyScores;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Spec 057 Lane B — answer-quality numbers for the admin AI dashboard.
 *
 * <p>What the scores are, precisely: the RAGAS metric definitions (faithfulness by claim
 * decomposition + entailment, answer relevancy by reverse-question embedding cosine, context
 * precision/recall against a reference) implemented in-house by {@code RagasEvaluator}, graded
 * by the LLM behind {@code JudgeClient}. Live turns are scored only when
 * {@code ai.audit.ragas-enabled} is on, and only reference-free metrics, so context
 * precision/recall stay empty in {@code rag_audit}. When {@code ai.eval.judge-*} is blank the
 * judge is the router default — the generator grading itself; {@code judge_model} is then NULL.
 */
@Service
@RequiredArgsConstructor
public class AiDashboardQualityService {

    static final int MIN_DAYS = 1;
    static final int MAX_DAYS = 365;

    private final QualityDashboardRepository repository;
    private final QualityEvalSnapshot snapshot;
    private final LlmTelemetryService telemetryService;
    private final AiProperties aiProperties;

    @Transactional(readOnly = true)
    public QualityDashboardResponse quality(Long callerTenantId, int days) {
        int window = Math.max(MIN_DAYS, Math.min(MAX_DAYS, days));
        String scope = telemetryService.resolveScope(
            telemetryService.canUsePlatformScope(callerTenantId) ? LlmTelemetryService.SCOPE_PLATFORM : null,
            callerTenantId);
        Long tenantId = LlmTelemetryService.SCOPE_PLATFORM.equals(scope) ? null : callerTenantId;

        OffsetDateTime to = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime from = to.minusDays(window).truncatedTo(ChronoUnit.DAYS);

        Bucket overall = repository.overall(tenantId, from, to);
        List<JudgeModelUse> judgeModels = new ArrayList<>();
        for (QualityDashboardRepository.JudgeModelRow r : repository.judgeModels(tenantId, from, to)) {
            judgeModels.add(new JudgeModelUse(r.judgeModel(), r.turns()));
        }
        Coverage coverage = new Coverage(overall.turns(), overall.judged(),
            overall.turns() == 0 ? null : overall.judged() / (double) overall.turns(), judgeModels);

        List<StrategyScores> byStrategy = new ArrayList<>();
        for (Bucket b : repository.byStrategy(tenantId, from, to)) {
            byStrategy.add(new StrategyScores(b.key(), b.turns(), b.judged(), b.scores()));
        }
        List<PromptScores> byPrompt = new ArrayList<>();
        for (Bucket b : repository.byPromptHash(tenantId, from, to)) {
            byPrompt.add(new PromptScores(b.key(), b.turns(), b.judged(), b.firstSeen(), b.lastSeen(), b.scores()));
        }

        QualityDashboardRepository.RefusalRow rr = repository.refusals(tenantId, from, to, RefusalMarkers.MARKERS);
        Refusals refusals = new Refusals(rr.delivered(), rr.refused(),
            rr.delivered() == 0 ? null : rr.refused() / (double) rr.delivered(),
            rr.degraded(), "marker-heuristic:spec-052", RefusalMarkers.MARKERS.size());

        JudgeConfig judgeConfig = judgeConfig();
        boolean empty = overall.judged() == 0;
        JsonNode harness = snapshot.get();

        return new QualityDashboardResponse(
            window, scope, to, estimates(empty, judgeConfig, judgeModels, harness != null),
            empty, empty ? QualityDashboardResponse.EMPTY_NO_JUDGED_TURNS : null,
            judgeConfig, coverage, overall.scores(), byStrategy, byPrompt, refusals, harness);
    }

    private JudgeConfig judgeConfig() {
        AiProperties.EvalConfig eval = aiProperties.getEval();
        String provider = blankToNull(eval.getJudgeProvider());
        String model = blankToNull(eval.getJudgeModel());
        return new JudgeConfig(aiProperties.getAudit().isRagasEnabled(),
            eval.isCrossFamily() || provider != null || model != null, provider, model,
            eval.getSamplingRate(), eval.isCrossFamily());
    }

    private static List<String> estimates(boolean empty, JudgeConfig cfg, List<JudgeModelUse> used, boolean harness) {
        List<String> out = new ArrayList<>();
        if (empty) {
            out.add("No judged turns in the period: every score is null (not zero) and the tab shows an empty state.");
        }
        if (!cfg.onlineJudgeEnabled()) {
            out.add("Online judging is off in this deployment (ai.audit.ragas-enabled=false): new turns are not scored.");
        }
        if (!cfg.judgePinned() || used.stream().anyMatch(u -> u.judgeModel() == null)) {
            out.add("Scores are LLM-judge estimates. The judge is not pinned (judge_model NULL), so the model that "
                + "answered also graded itself; self-preference bias makes faithfulness an upper bound.");
        } else if (cfg.crossFamily()) {
            out.add("Cross-family judge: claude-proxy answers are graded by codex (GPT) and codex answers by claude-proxy, "
                + "so no model grades itself. Scores are still LLM-judge estimates, not calibrated against human labels.");
        } else {
            out.add("Scores are LLM-judge estimates, not human labels; the judge has not been calibrated against humans.");
        }
        out.add("Answer relevancy depends on the embedding model as well as the judge.");
        out.add("Context precision / recall need a reference answer; live turns never carry one, so they are normally empty.");
        out.add("Groundedness is the legacy pre-Spec-050 self-rating and is no longer written.");
        out.add("Refusal rate is a heuristic: substring match of the Spec 052 pt-BR + Spanish refusal phrases and the "
            + "fixed unsupported-language refusal; other English refusals "
            + "are missed and honest \"not in the profile\" answers are counted.");
        out.add(harness
            ? "Harness verdicts are heuristic (run.py) and were read by a human only in the Spec 052 report; the snapshot is a frozen copy, not live."
            : "Harness snapshot not bundled in this build.");
        return out;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
