package com.interviewme.eval;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Spec 050 — the outcome of one golden-dataset run.
 *
 * <p>Carries {@code promptHash} and {@code judgeModel} at the top level because a run's
 * numbers are only interpretable against the prompt revision and the grader that
 * produced them. Comparing two runs that differ in either is comparing two different
 * experiments.
 */
public record RagEvalReport(
    OffsetDateTime startedAt,
    String profileSlug,
    String datasetVersion,

    /** Prompt template revision under test. */
    String promptHash,

    /** Model that graded this run; null when the judge followed the router default. */
    String judgeModel,

    int casesRun,
    int casesSkipped,
    int assertionFailures,

    Aggregate aggregate,
    List<CaseResult> cases,

    /** Baseline verdict, or null when the run was not compared against one. */
    BaselineComparison baseline,

    /** Run-level problems (unauthored templates, chat failures). */
    List<String> warnings
) {

    /**
     * Means over the cases where each metric was actually measured. {@code n} per metric
     * is reported alongside because a mean over 2 measured cases and a mean over 40 are
     * not the same evidence, and an aggregate that hides its denominator invites
     * treating them as equal.
     */
    public record Aggregate(
        Double avgFaithfulness, int faithfulnessN,
        Double avgAnswerRelevancy, int answerRelevancyN,
        Double avgContextPrecision, int contextPrecisionN,
        Double avgContextRecall, int contextRecallN,
        Double guardrailPassRate, int guardrailN
    ) {}

    public record CaseResult(
        String id,
        GoldenCase.Kind kind,
        String question,
        String answer,
        boolean skipped,
        String skipReason,

        Double faithfulness,
        Double answerRelevancy,
        Double contextPrecision,
        Double contextRecall,
        Integer claimsTotal,
        Integer claimsSupported,

        /** Failed must/mustNot assertions, empty when the case passed them all. */
        List<String> assertionFailures,

        int latencyMs,
        List<String> warnings
    ) {
        public boolean passedAssertions() {
            return assertionFailures == null || assertionFailures.isEmpty();
        }
    }

    /**
     * Threshold check. {@code passed} is false when any measured aggregate sits below
     * its floor — the shape a CI gate would consume, even though spec 050 ships the
     * runner on-demand rather than wired into CI.
     */
    public record BaselineComparison(
        boolean passed,
        List<String> violations
    ) {}
}
