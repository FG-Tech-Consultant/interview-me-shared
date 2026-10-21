package com.interviewme.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.eval.RagasScores;
import com.interviewme.aichat.observability.LlmObservability;
import com.interviewme.aichat.observability.ObservationType;
import com.interviewme.aichat.observability.ObservedSpan;
import com.interviewme.aichat.observability.TraceRef;
import com.interviewme.aichat.service.RagasEvaluationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * impl/langfuse — what is left of {@code RagAuditService} once Langfuse holds the trace.
 *
 * <p>main persisted one {@code rag_audit} row per answered turn (question, full trace jsonb,
 * prompt breakdown, tokens, cost) and then wrote the RAGAS scores back onto it. Here the
 * trace is already in Langfuse, so this service only grades the turn and posts the result
 * as Langfuse <em>scores</em> on that trace. The judge calls themselves run inside an
 * EVALUATOR observation resumed on the same trace, so "what did grading this turn cost" is
 * visible next to the turn — main kept that only as {@code request_kind=RAGAS_EVAL} rows.
 *
 * <p>The RAGAS implementation ({@code RagasEvaluator}, Spec 050) stays in-app on purpose:
 * Langfuse's managed LLM-as-a-judge needs an LLM connection with structured output that
 * Langfuse itself calls, which means pointing the Langfuse worker at the claude-proxy and
 * re-creating claim-level faithfulness as an evaluator prompt. See the comparison doc.
 *
 * <p>Off the chat hot path ({@link Async}); every failure is logged and swallowed.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TurnEvaluationService {

    private final RagasEvaluationService ragasService;
    private final AiProperties aiProperties;
    private final LlmObservability observability;

    /** Inputs of one answered turn. */
    public record EvalContext(Long tenantId, String question, String retrievedContext, String answer) {}

    @Async
    public void evaluateAsync(EvalContext ctx, TraceRef trace) {
        if (!aiProperties.getAudit().isRagasEnabled()
                || ctx.answer() == null || ctx.answer().isBlank()
                || ctx.retrievedContext() == null) {
            return;
        }
        try (ObservedSpan eval = observability.resume(trace, "rag.evaluate", ObservationType.EVALUATOR)) {
            RagasScores scores = ragasService.evaluate(
                ctx.tenantId(), ctx.question(), ctx.retrievedContext(), ctx.answer());
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("faithfulness", clean(scores.faithfulness()));
            summary.put("answer_relevancy", clean(scores.answerRelevancy()));
            summary.put("context_precision", clean(scores.contextPrecision()));
            summary.put("context_recall", clean(scores.contextRecall()));
            summary.put("claims_supported", scores.claimsSupported());
            summary.put("claims_total", scores.claimsTotal());
            eval.output(summary)
                .metadata("judge_model", scores.judgeModel())
                .metadata("warnings", scores.warnings());

            String comment = scores.judgeModel() != null ? "judge=" + scores.judgeModel() : null;
            score(trace, "ragas.faithfulness", scores.faithfulness(), comment);
            score(trace, "ragas.answer_relevancy", scores.answerRelevancy(), comment);
            score(trace, "ragas.context_precision", scores.contextPrecision(), comment);
            score(trace, "ragas.context_recall", scores.contextRecall(), comment);
        } catch (Exception e) {
            log.warn("RAG evaluation failed tenantId={}: {}", ctx.tenantId(), e.getMessage());
        }
    }

    /**
     * Spec 050 rule kept: a null / sentinel score means "not measured" and is NOT sent —
     * posting 0.0 would be indistinguishable from a real quality collapse.
     */
    private void score(TraceRef trace, String name, Double value, String comment) {
        Double v = clean(value);
        if (v != null) {
            observability.score(trace, name, v, comment);
        }
    }

    /** RAGAS returns -1.0 sentinels for missing scores; keep only valid [0,1]. */
    private static Double clean(Double v) {
        return (v == null || v < 0) ? null : v;
    }
}
