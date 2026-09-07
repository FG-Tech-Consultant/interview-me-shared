package com.interviewme.aichat.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.eval.RagasEvaluator;
import com.interviewme.aichat.eval.RagasScores;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Entry point for RAG quality scoring on live traffic.
 *
 * <p>Spec 050 moved the actual measurement into {@link RagasEvaluator}, which implements
 * the real RAGAS metrics (claim-level faithfulness, embedding-based answer relevancy).
 * What stays here is the online policy around it: which turns get graded, and making
 * sure a grading failure can never affect the visitor's chat.
 *
 * <p>Sampling exists because the honest metrics cost more than the vibe check they
 * replaced — faithfulness alone is two judge calls where the old holistic prompt was
 * one. Grading every message would roughly triple chat LLM spend for a signal that is
 * statistical anyway: quality trends are read over hundreds of messages, so a sample
 * answers the same question for a fraction of the cost. Set
 * {@code ai.eval.sampling-rate=1.0} to grade everything (the default, preserving
 * pre-050 coverage), or lower it once traffic makes that expensive.
 */
@Service
@Slf4j
public class RagasEvaluationService {

    /**
     * Spec 050 — {@code llm_usage_event.request_kind} for judge calls. Evaluation is
     * infrastructure spend, not conversation spend: analytics that answer "what did
     * this interview cost?" must exclude it, and analytics that answer "what does
     * quality measurement cost?" need it isolated.
     */
    public static final String REQUEST_KIND = "RAGAS_EVAL";

    private final RagasEvaluator evaluator;
    private final AiProperties aiProperties;

    public RagasEvaluationService(RagasEvaluator evaluator, AiProperties aiProperties) {
        this.evaluator = evaluator;
        this.aiProperties = aiProperties;
    }

    /**
     * Scores one answered turn, or returns a not-measured result when this turn was not
     * sampled. Never throws: the caller is an async audit path and a grading failure
     * must not surface anywhere near the conversation.
     */
    public RagasScores evaluate(Long tenantId, String question, String context, String answer) {
        if (!sampled()) {
            return RagasScores.empty(null, List.of("skipped:not-sampled"));
        }
        try {
            RagasScores scores = evaluator.evaluate(tenantId, question, context, answer);
            log.info("RAGAS tenantId={} faithfulness={} answerRelevancy={} claims={}/{} judge={} warnings={}",
                tenantId, scores.faithfulness(), scores.answerRelevancy(),
                scores.claimsSupported(), scores.claimsTotal(),
                scores.judgeModel(), scores.warnings());
            return scores;
        } catch (Exception e) {
            log.warn("RAGAS evaluation failed tenantId={}: {}", tenantId, e.toString());
            return RagasScores.empty(null, List.of("failed:" + e.getClass().getSimpleName()));
        }
    }

    private boolean sampled() {
        double rate = aiProperties.getEval().getSamplingRate();
        if (rate >= 1.0) {
            return true;
        }
        if (rate <= 0.0) {
            return false;
        }
        return ThreadLocalRandom.current().nextDouble() < rate;
    }
}
