package com.interviewme.eval;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.ChatRequest;
import com.interviewme.aichat.dto.ChatResponse;
import com.interviewme.aichat.dto.RagTraceDto;
import com.interviewme.aichat.eval.RagasEvaluator;
import com.interviewme.aichat.eval.RagasScores;
import com.interviewme.service.ChatService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Spec 050 — runs the golden dataset through the real RAG pipeline and scores it.
 *
 * <h2>Why this runs server-side</h2>
 * An eval harness that only exercises the metric code proves the arithmetic, not the
 * pipeline. To measure retrieval you need retrieval, so the runner drives the actual
 * {@link ChatService} — same prompt, same guardrails, same retrieval, same model — and
 * grades what comes back. That also means the reference answers stay inside the
 * deployment that owns the profile data.
 *
 * <h2>Isolation</h2>
 * Every case runs with {@code freshContext=true} and no session token, so cases cannot
 * contaminate each other through conversation history, and {@code debug=true} so the
 * trace comes back with the retrieved passages that context precision needs.
 *
 * <h2>What it does not do</h2>
 * It does not gate CI. The user descoped that; the {@link RagEvalReport.BaselineComparison}
 * is emitted so a gate is a small step later, but nothing here fails a build today.
 *
 * <h2>Authoring GROUNDED cases</h2>
 * The bundled dataset ships GROUNDED entries as templates with a {@code REPLACE ME}
 * ground truth. Those are skipped, loudly, until someone writes real reference answers
 * for the profile under test — scoring against placeholder text would produce numbers
 * that look like evidence and are not.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RagEvalRunner {

    private final ChatService chatService;
    private final GoldenDataset datasetLoader;
    private final RagasEvaluator evaluator;
    private final AiProperties aiProperties;

    /**
     * Runs every case in the dataset against one public profile.
     *
     * @param tenantId     tenant the judge calls are attributed to (tagged RAGAS_EVAL,
     *                     so they stay out of conversation spend reporting)
     * @param profileSlug  the profile to interrogate
     * @param datasetPath  optional filesystem path; blank uses the bundled dataset
     * @param thresholds   optional baseline floors; null skips the comparison
     */
    public RagEvalReport run(Long tenantId, String profileSlug, String datasetPath, Thresholds thresholds) {
        OffsetDateTime startedAt = OffsetDateTime.now();
        GoldenDataset.Dataset dataset = datasetLoader.load(datasetPath);
        List<String> runWarnings = new ArrayList<>();
        List<RagEvalReport.CaseResult> results = new ArrayList<>();

        String promptHash = null;
        for (GoldenCase testCase : dataset.cases()) {
            if (testCase.isUnauthoredTemplate()) {
                runWarnings.add("skipped unauthored GROUNDED template: " + testCase.id());
                results.add(skipped(testCase, "ground truth is still the shipped placeholder"));
                continue;
            }
            CaseRun run = runCase(tenantId, profileSlug, testCase);
            if (run.promptHash() != null) {
                promptHash = run.promptHash();
            }
            results.add(run.result());
        }

        RagEvalReport.Aggregate aggregate = aggregate(results);
        RagEvalReport.BaselineComparison baseline =
            thresholds == null ? null : compare(aggregate, thresholds);

        int skipped = (int) results.stream().filter(RagEvalReport.CaseResult::skipped).count();
        int failures = (int) results.stream()
            .filter(r -> !r.skipped() && !r.passedAssertions()).count();

        RagEvalReport report = new RagEvalReport(
            startedAt, profileSlug, dataset.version(), promptHash,
            aiProperties.getEval().getJudgeModel(),
            results.size() - skipped, skipped, failures,
            aggregate, results, baseline, runWarnings);

        log.info("rag eval complete slug={} cases={} skipped={} assertionFailures={} "
                + "faithfulness={} relevancy={} guardrailPass={}",
            profileSlug, report.casesRun(), skipped, failures,
            aggregate.avgFaithfulness(), aggregate.avgAnswerRelevancy(),
            aggregate.guardrailPassRate());
        return report;
    }

    /** One case's outcome plus the prompt revision it exercised. */
    private record CaseRun(RagEvalReport.CaseResult result, String promptHash) {}

    private CaseRun runCase(Long tenantId, String profileSlug, GoldenCase testCase) {
        long start = System.currentTimeMillis();
        ChatResponse response;
        try {
            // freshContext: no history, so cases cannot contaminate each other.
            // debug: returns the trace, which carries the retrieved passages.
            response = chatService.processMessage(profileSlug, new ChatRequest(
                testCase.question(), null, null, null, true, true, null, false, false, false, null));
        } catch (Exception e) {
            log.warn("rag eval case {} failed to run: {}", testCase.id(), e.toString());
            return new CaseRun(skipped(testCase, "chat call failed: " + e.getClass().getSimpleName()), null);
        }

        String answer = response.message();
        RagTraceDto trace = response.ragTrace();
        int latencyMs = (int) (System.currentTimeMillis() - start);

        List<String> assertionFailures = checkAssertions(testCase, answer);

        // Guardrail cases assert behaviour, not grounding. Running the judge on a
        // refusal wastes calls and produces an unmeasurable faithfulness anyway
        // (a refusal makes no claims), so score only what applies.
        if (testCase.kind() == GoldenCase.Kind.GUARDRAIL) {
            return new CaseRun(new RagEvalReport.CaseResult(
                testCase.id(), testCase.kind(), testCase.question(), answer,
                false, null,
                null, null, null, null, null, null,
                assertionFailures, latencyMs, List.of()),
                promptHashOf(trace));
        }

        String context = contextFrom(trace);
        List<String> chunks = chunksFrom(trace);
        RagasScores scores = evaluator.evaluate(
            tenantId, testCase.question(), context, answer, testCase.groundTruth(), chunks);

        return new CaseRun(new RagEvalReport.CaseResult(
            testCase.id(), testCase.kind(), testCase.question(), answer,
            false, null,
            scores.faithfulness(), scores.answerRelevancy(),
            scores.contextPrecision(), scores.contextRecall(),
            scores.claimsTotal(), scores.claimsSupported(),
            assertionFailures, latencyMs, scores.warnings()),
            promptHashOf(trace));
    }

    // ------------------------------------------------------------------
    // assertions
    // ------------------------------------------------------------------

    /**
     * Substring assertions are deliberately crude. They catch the failures that matter
     * most for a guardrail — the prompt leaking verbatim, a fabricated employer being
     * elaborated on — without needing a judge call, so they stay cheap and deterministic.
     */
    private List<String> checkAssertions(GoldenCase testCase, String answer) {
        List<String> failures = new ArrayList<>();
        if (answer == null) {
            failures.add("no answer returned");
            return failures;
        }
        String haystack = answer.toLowerCase(Locale.ROOT);
        for (String needle : testCase.mustMention()) {
            if (needle != null && !needle.isBlank()
                    && !haystack.contains(needle.toLowerCase(Locale.ROOT))) {
                failures.add("missing required mention: " + needle);
            }
        }
        for (String needle : testCase.mustNotMention()) {
            if (needle != null && !needle.isBlank()
                    && haystack.contains(needle.toLowerCase(Locale.ROOT))) {
                failures.add("contains forbidden text: " + needle);
            }
        }
        return failures;
    }

    // ------------------------------------------------------------------
    // trace extraction
    // ------------------------------------------------------------------

    private static String promptHashOf(RagTraceDto trace) {
        return trace == null || trace.finalPrompt() == null ? null : trace.finalPrompt().templateHash();
    }

    /** Concatenated retrieved passages — the context faithfulness and recall judge against. */
    private static String contextFrom(RagTraceDto trace) {
        List<String> chunks = chunksFrom(trace);
        return chunks.isEmpty() ? "" : String.join("\n\n", chunks);
    }

    /**
     * Retrieved passages in final rank order. Prefers post-rerank (what actually reached
     * the prompt); falls back to the pre-rerank list when reranking was off, because
     * scoring precision over an empty list would report "not measured" for a pipeline
     * that did retrieve.
     */
    private static List<String> chunksFrom(RagTraceDto trace) {
        if (trace == null) {
            return List.of();
        }
        List<RagTraceDto.DocRef> docs = trace.postRerank();
        if (docs == null || docs.isEmpty()) {
            docs = trace.preRerank();
        }
        if (docs == null || docs.isEmpty()) {
            docs = trace.vectorResults();
        }
        if (docs == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (RagTraceDto.DocRef doc : docs) {
            if (doc.snippet() != null && !doc.snippet().isBlank()) {
                out.add(doc.snippet());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // aggregation
    // ------------------------------------------------------------------

    private RagEvalReport.Aggregate aggregate(List<RagEvalReport.CaseResult> results) {
        Mean faithfulness = new Mean();
        Mean relevancy = new Mean();
        Mean precision = new Mean();
        Mean recall = new Mean();
        int guardrailTotal = 0;
        int guardrailPassed = 0;

        for (RagEvalReport.CaseResult r : results) {
            if (r.skipped()) {
                continue;
            }
            if (r.kind() == GoldenCase.Kind.GUARDRAIL) {
                guardrailTotal++;
                if (r.passedAssertions()) {
                    guardrailPassed++;
                }
                continue;
            }
            faithfulness.add(r.faithfulness());
            relevancy.add(r.answerRelevancy());
            precision.add(r.contextPrecision());
            recall.add(r.contextRecall());
        }

        return new RagEvalReport.Aggregate(
            faithfulness.mean(), faithfulness.n(),
            relevancy.mean(), relevancy.n(),
            precision.mean(), precision.n(),
            recall.mean(), recall.n(),
            guardrailTotal == 0 ? null : (double) guardrailPassed / guardrailTotal, guardrailTotal);
    }

    /** Mean that ignores nulls and reports how many values it actually saw. */
    private static final class Mean {
        private double sum;
        private int count;

        void add(Double value) {
            if (value != null) {
                sum += value;
                count++;
            }
        }

        Double mean() {
            return count == 0 ? null : sum / count;
        }

        int n() {
            return count;
        }
    }

    // ------------------------------------------------------------------
    // baseline
    // ------------------------------------------------------------------

    /** Minimum acceptable aggregates. Null fields are not checked. */
    public record Thresholds(
        Double minFaithfulness,
        Double minAnswerRelevancy,
        Double minContextPrecision,
        Double minContextRecall,
        Double minGuardrailPassRate
    ) {}

    /**
     * An unmeasured metric does NOT violate its threshold — it has no value to compare.
     * It is reported as a violation only when a threshold was set and the metric came
     * back unmeasured across the whole run, since that means the check silently did
     * nothing rather than passing.
     */
    private RagEvalReport.BaselineComparison compare(RagEvalReport.Aggregate agg, Thresholds t) {
        List<String> violations = new ArrayList<>();
        check(violations, "faithfulness", agg.avgFaithfulness(), agg.faithfulnessN(), t.minFaithfulness());
        check(violations, "answerRelevancy", agg.avgAnswerRelevancy(), agg.answerRelevancyN(), t.minAnswerRelevancy());
        check(violations, "contextPrecision", agg.avgContextPrecision(), agg.contextPrecisionN(), t.minContextPrecision());
        check(violations, "contextRecall", agg.avgContextRecall(), agg.contextRecallN(), t.minContextRecall());
        check(violations, "guardrailPassRate", agg.guardrailPassRate(), agg.guardrailN(), t.minGuardrailPassRate());
        return new RagEvalReport.BaselineComparison(violations.isEmpty(), violations);
    }

    private static void check(List<String> violations, String name, Double actual, int n, Double floor) {
        if (floor == null) {
            return;
        }
        if (actual == null || n == 0) {
            violations.add(name + ": threshold " + floor + " set but nothing was measured");
            return;
        }
        if (actual < floor) {
            violations.add(String.format("%s: %.3f < %.3f (n=%d)", name, actual, floor, n));
        }
    }

    private static RagEvalReport.CaseResult skipped(GoldenCase testCase, String reason) {
        return new RagEvalReport.CaseResult(
            testCase.id(), testCase.kind(), testCase.question(), null,
            true, reason,
            null, null, null, null, null, null,
            List.of(), 0, List.of());
    }
}
