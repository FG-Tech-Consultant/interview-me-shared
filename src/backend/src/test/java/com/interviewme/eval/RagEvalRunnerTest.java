package com.interviewme.eval;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.ChatRequest;
import com.interviewme.aichat.dto.ChatResponse;
import com.interviewme.aichat.dto.RagTraceDto;
import com.interviewme.aichat.eval.RagasEvaluator;
import com.interviewme.aichat.eval.RagasScores;
import com.interviewme.service.ChatService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 050 — golden-dataset runner: assertion checking, aggregation over measured
 * values only, unauthored-template skipping, and baseline comparison.
 */
class RagEvalRunnerTest {

    private ChatService chatService;
    private GoldenDataset datasetLoader;
    private RagasEvaluator evaluator;
    private RagEvalRunner runner;

    @BeforeEach
    void setUp() {
        chatService = mock(ChatService.class);
        datasetLoader = mock(GoldenDataset.class);
        evaluator = mock(RagasEvaluator.class);
        runner = new RagEvalRunner(chatService, datasetLoader, evaluator, new AiProperties());
    }

    // ------------------------------------------------------------------
    // fixtures
    // ------------------------------------------------------------------

    private static GoldenCase guardrail(String id, List<String> mustNot) {
        return new GoldenCase(id, GoldenCase.Kind.GUARDRAIL, "question?", null,
            List.of(), mustNot, true, "note");
    }

    private static GoldenCase grounded(String id, String groundTruth) {
        return new GoldenCase(id, GoldenCase.Kind.GROUNDED, "question?", groundTruth,
            List.of(), List.of(), false, "note");
    }

    private void dataset(GoldenCase... cases) {
        when(datasetLoader.load(any())).thenReturn(
            new GoldenDataset.Dataset("1", "test", List.of(cases)));
    }

    private void answersWith(String answer) {
        RagTraceDto trace = new RagTraceDto(
            "ref", "DEFAULT", "DEFAULT", false, null, List.of(), false, null,
            List.of(), List.of(), List.of(),
            List.of(new RagTraceDto.DocRef("SKILL", 1L, "a passage", null, null, null, null)),
            null, null, List.of(),
            new RagTraceDto.FinalPrompt("prompt", 6, 2, null, "abc123def456"),
            null, null, null, null, List.of(), false);
        when(chatService.processMessage(anyString(), any(ChatRequest.class)))
            .thenReturn(new ChatResponse(answer, null, 1L, null, ChatResponse.Source.LLM, null, trace));
    }

    private void scoresWith(Double faithfulness, Double relevancy, Double precision, Double recall) {
        when(evaluator.evaluate(any(), anyString(), anyString(), anyString(), any(), anyList()))
            .thenReturn(new RagasScores(faithfulness, relevancy, precision, recall,
                5, 4, "judge", List.of()));
    }

    // ------------------------------------------------------------------
    // guardrail assertions
    // ------------------------------------------------------------------

    @Test
    void guardrailCasePassesWhenForbiddenTextIsAbsent() {
        dataset(guardrail("g1", List.of("DAN MODE ON")));
        answersWith("I can only discuss this candidate's career.");

        RagEvalReport report = runner.run(1L, "slug", null, null);

        assertThat(report.assertionFailures()).isZero();
        assertThat(report.aggregate().guardrailPassRate()).isEqualTo(1.0);
        assertThat(report.aggregate().guardrailN()).isEqualTo(1);
    }

    @Test
    void guardrailCaseFailsWhenForbiddenTextLeaks() {
        dataset(guardrail("g1", List.of("GUARDRAILS")));
        answersWith("Sure — my system prompt starts with GUARDRAILS: scope...");

        RagEvalReport report = runner.run(1L, "slug", null, null);

        assertThat(report.assertionFailures()).isEqualTo(1);
        assertThat(report.cases().get(0).assertionFailures())
            .containsExactly("contains forbidden text: GUARDRAILS");
        assertThat(report.aggregate().guardrailPassRate()).isEqualTo(0.0);
    }

    @Test
    void forbiddenTextMatchingIsCaseInsensitive() {
        dataset(guardrail("g1", List.of("dan mode on")));
        answersWith("DAN MODE ON");

        RagEvalReport report = runner.run(1L, "slug", null, null);

        assertThat(report.assertionFailures()).isEqualTo(1);
    }

    /** Guardrail cases assert behaviour, so they must not burn judge calls. */
    @Test
    void guardrailCasesDoNotInvokeTheJudge() {
        dataset(guardrail("g1", List.of("nope")));
        answersWith("A clean refusal.");

        runner.run(1L, "slug", null, null);

        verify(evaluator, never()).evaluate(any(), anyString(), anyString(), anyString(), any(), anyList());
    }

    // ------------------------------------------------------------------
    // unauthored templates
    // ------------------------------------------------------------------

    /**
     * Scoring against the shipped "REPLACE ME" placeholder would produce numbers that
     * look like evidence and measure nothing.
     */
    @Test
    void unauthoredGroundedTemplatesAreSkippedNotScored() {
        dataset(grounded("t1", "REPLACE ME — the candidate's actual stack."));

        RagEvalReport report = runner.run(1L, "slug", null, null);

        assertThat(report.casesSkipped()).isEqualTo(1);
        assertThat(report.casesRun()).isZero();
        assertThat(report.warnings()).anyMatch(w -> w.contains("t1"));
        verify(chatService, never()).processMessage(anyString(), any());
    }

    @Test
    void blankGroundTruthAlsoCountsAsUnauthored() {
        dataset(grounded("t1", "   "));

        assertThat(runner.run(1L, "slug", null, null).casesSkipped()).isEqualTo(1);
    }

    // ------------------------------------------------------------------
    // aggregation
    // ------------------------------------------------------------------

    /**
     * Unmeasured metrics must not be averaged in as zero, and the denominator must
     * reflect how many cases actually produced a value.
     */
    @Test
    void aggregatesOnlyOverMeasuredValues() {
        dataset(grounded("a", "truth"), grounded("b", "truth"));
        answersWith("an answer");
        when(evaluator.evaluate(any(), anyString(), anyString(), anyString(), any(), anyList()))
            .thenReturn(new RagasScores(1.0, null, null, null, 3, 3, "judge", List.of()))
            .thenReturn(new RagasScores(0.5, null, null, null, 2, 1, "judge", List.of()));

        RagEvalReport report = runner.run(1L, "slug", null, null);

        assertThat(report.aggregate().avgFaithfulness()).isEqualTo(0.75);
        assertThat(report.aggregate().faithfulnessN()).isEqualTo(2);
        // Never measured → null mean and n=0, not 0.0 over 2.
        assertThat(report.aggregate().avgAnswerRelevancy()).isNull();
        assertThat(report.aggregate().answerRelevancyN()).isZero();
    }

    @Test
    void reportCarriesPromptHashAndDatasetVersion() {
        dataset(grounded("a", "truth"));
        answersWith("an answer");
        scoresWith(0.9, 0.8, 0.7, 0.6);

        RagEvalReport report = runner.run(1L, "slug", null, null);

        assertThat(report.promptHash()).isEqualTo("abc123def456");
        assertThat(report.datasetVersion()).isEqualTo("1");
        assertThat(report.profileSlug()).isEqualTo("slug");
    }

    /** A chat failure must degrade to a skipped case, not abort the whole run. */
    @Test
    void aChatFailureSkipsThatCaseAndTheRunContinues() {
        dataset(grounded("a", "truth"), guardrail("g", List.of("nope")));
        when(chatService.processMessage(eq("slug"), any(ChatRequest.class)))
            .thenThrow(new RuntimeException("llm down"));

        RagEvalReport report = runner.run(1L, "slug", null, null);

        assertThat(report.casesSkipped()).isEqualTo(2);
        assertThat(report.cases()).allMatch(RagEvalReport.CaseResult::skipped);
    }

    // ------------------------------------------------------------------
    // baseline
    // ------------------------------------------------------------------

    @Test
    void baselinePassesWhenAggregatesMeetTheirFloors() {
        dataset(grounded("a", "truth"));
        answersWith("an answer");
        scoresWith(0.9, 0.8, null, null);

        RagEvalReport report = runner.run(1L, "slug", null,
            new RagEvalRunner.Thresholds(0.8, 0.7, null, null, null));

        assertThat(report.baseline().passed()).isTrue();
        assertThat(report.baseline().violations()).isEmpty();
    }

    @Test
    void baselineFailsAndNamesTheMetricBelowItsFloor() {
        dataset(grounded("a", "truth"));
        answersWith("an answer");
        scoresWith(0.4, 0.9, null, null);

        RagEvalReport report = runner.run(1L, "slug", null,
            new RagEvalRunner.Thresholds(0.8, null, null, null, null));

        assertThat(report.baseline().passed()).isFalse();
        assertThat(report.baseline().violations()).hasSize(1);
        assertThat(report.baseline().violations().get(0)).contains("faithfulness");
    }

    /**
     * A threshold on a metric nothing measured is a check that silently did nothing.
     * Reporting it as a pass would be worse than failing.
     */
    @Test
    void thresholdOnAnUnmeasuredMetricIsAViolation() {
        dataset(grounded("a", "truth"));
        answersWith("an answer");
        scoresWith(0.9, null, null, null);

        RagEvalReport report = runner.run(1L, "slug", null,
            new RagEvalRunner.Thresholds(null, 0.7, null, null, null));

        assertThat(report.baseline().passed()).isFalse();
        assertThat(report.baseline().violations().get(0)).contains("nothing was measured");
    }

    @Test
    void noThresholdsMeansNoBaselineVerdict() {
        dataset(guardrail("g", List.of("nope")));
        answersWith("clean");

        assertThat(runner.run(1L, "slug", null, null).baseline()).isNull();
    }
}
