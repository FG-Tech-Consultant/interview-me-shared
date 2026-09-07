package com.interviewme.aichat.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.interviewme.aichat.client.EmbeddingClient;
import com.interviewme.aichat.config.AiProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 050 — deterministic tests for the metric arithmetic.
 *
 * <p>The judge is stubbed with canned JSON, so these assert what the evaluator computes
 * from a grading, never what a model happens to say. That is the whole point: the
 * pre-050 implementation could not be tested this way because its output was whatever
 * one prose reply happened to contain.
 *
 * <p>Fixtures are written with single quotes and converted by {@link #reply}, which
 * keeps the JSON readable instead of drowning it in backslashes.
 */
class RagasEvaluatorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JudgeClient judge;
    private EmbeddingClient embeddingClient;
    private AiProperties props;

    /** Judge replies, returned in order — the evaluator makes several calls per metric. */
    private final Deque<String> replies = new ArrayDeque<>();

    @BeforeEach
    void setUp() {
        judge = mock(JudgeClient.class);
        embeddingClient = mock(EmbeddingClient.class);
        props = new AiProperties();
        when(judge.judgeModel()).thenReturn("test-judge");
        when(judge.askJson(any(), anyString(), anyString()))
            .thenAnswer(inv -> replies.isEmpty() ? null : parse(replies.poll()));
    }

    /** Queues a judge reply, translating single quotes to JSON double quotes. */
    private void reply(String singleQuotedJson) {
        replies.add(singleQuotedJson.replace('\'', '"'));
    }

    private static JsonNode parse(String json) {
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("bad test fixture: " + json, e);
        }
    }

    private RagasEvaluator evaluator() {
        return new RagasEvaluator(judge, props, embeddingClient);
    }

    private RagasEvaluator evaluatorWithoutEmbeddings() {
        return new RagasEvaluator(judge, props, null);
    }

    /** Queues the "answer makes no claims" reply, for tests focused on another metric. */
    private void noClaims() {
        reply("{'claims': []}");
    }

    // ------------------------------------------------------------------
    // faithfulness
    // ------------------------------------------------------------------

    @Test
    void faithfulnessIsSupportedClaimsOverTotalClaims() {
        reply("{'claims': ['He worked at Acme', 'He led a team of 5', 'He knows Rust']}");
        reply("{'verdicts': [{'index':0,'verdict':1},{'index':1,'verdict':1},{'index':2,'verdict':0}]}");

        RagasScores scores = evaluatorWithoutEmbeddings()
            .evaluate(1L, "Tell me about him", "Acme. Led 5 people.", "answer");

        assertThat(scores.faithfulness()).isEqualTo(2.0 / 3.0);
        assertThat(scores.claimsTotal()).isEqualTo(3);
        assertThat(scores.claimsSupported()).isEqualTo(2);
        assertThat(scores.judgeModel()).isEqualTo("test-judge");
    }

    /**
     * A judge that returns fewer verdicts than claims must not be able to raise the
     * score by shrinking the denominator — the missing claims count as unsupported.
     */
    @Test
    void partialVerdictsCountMissingClaimsAsUnsupported() {
        reply("{'claims': ['a', 'b', 'c', 'd']}");
        reply("{'verdicts': [{'index':0,'verdict':1},{'index':1,'verdict':1}]}");

        RagasScores scores = evaluatorWithoutEmbeddings().evaluate(1L, "q", "context", "answer");

        assertThat(scores.faithfulness()).isEqualTo(0.5); // 2 supported / 4 claims, not 2/2
        assertThat(scores.warnings()).anyMatch(w -> w.startsWith("faithfulness:partial-verdicts"));
    }

    /**
     * A refusal asserts nothing. Scoring it 1.0 would let a pipeline that refuses
     * everything report perfect faithfulness.
     */
    @Test
    void answerWithNoClaimsIsNotMeasuredRatherThanPerfect() {
        noClaims();

        RagasScores scores = evaluatorWithoutEmbeddings()
            .evaluate(1L, "q", "context", "I can only discuss his career.");

        assertThat(scores.faithfulness()).isNull();
        assertThat(scores.claimsTotal()).isZero();
        assertThat(scores.warnings()).contains("faithfulness:no-claims");
    }

    @Test
    void unparseableJudgeReplyLeavesFaithfulnessUnmeasured() {
        replies.clear(); // askJson returns null → judge failure

        RagasScores scores = evaluatorWithoutEmbeddings().evaluate(1L, "q", "context", "answer");

        assertThat(scores.faithfulness()).isNull();
        assertThat(scores.hasAnyScore()).isFalse();
        assertThat(scores.warnings()).contains("claims:judge-unparseable");
    }

    @Test
    void claimsAreCappedAtConfiguredMaximum() {
        props.getEval().setMaxClaims(2);
        reply("{'claims': ['a', 'b', 'c', 'd', 'e']}");
        reply("{'verdicts': [{'index':0,'verdict':1},{'index':1,'verdict':1}]}");

        RagasScores scores = evaluatorWithoutEmbeddings().evaluate(1L, "q", "ctx", "answer");

        assertThat(scores.claimsTotal()).isEqualTo(2);
        assertThat(scores.warnings()).contains("claims:capped-at:2");
    }

    @Test
    void missingContextLeavesFaithfulnessUnmeasured() {
        RagasScores scores = evaluatorWithoutEmbeddings().evaluate(1L, "q", "  ", "answer");

        assertThat(scores.faithfulness()).isNull();
        assertThat(scores.warnings()).contains("faithfulness:no-context");
    }

    // ------------------------------------------------------------------
    // answer relevancy
    // ------------------------------------------------------------------

    @Test
    void answerRelevancyIsMeanCosineToReverseGeneratedQuestions() {
        noClaims();
        reply("{'questions': ['What is his stack?', 'Which languages does he use?']}");

        // Original question, then one identical vector (cosine 1) and one orthogonal (0).
        when(embeddingClient.embedBatch(any())).thenReturn(List.of(
            new float[]{1, 0},
            new float[]{1, 0},
            new float[]{0, 1}));

        RagasScores scores = evaluator().evaluate(1L, "What is his stack?", "ctx", "answer");

        assertThat(scores.answerRelevancy()).isCloseTo(0.5, within(1e-9));
    }

    /**
     * No embedding client means relevancy is unmeasurable. Recording 0.0 would look
     * exactly like every answer having drifted off-topic.
     */
    @Test
    void relevancyIsNullWithoutAnEmbeddingClient() {
        noClaims();

        RagasScores scores = evaluatorWithoutEmbeddings().evaluate(1L, "q", "ctx", "answer");

        assertThat(scores.answerRelevancy()).isNull();
        assertThat(scores.warnings()).contains("relevancy:no-embedding-client");
    }

    @Test
    void relevancyIsNullWhenEmbeddingBatchSizeIsWrong() {
        noClaims();
        reply("{'questions': ['a', 'b']}");
        when(embeddingClient.embedBatch(any())).thenReturn(List.of(new float[]{1, 0}));

        RagasScores scores = evaluator().evaluate(1L, "q", "ctx", "answer");

        assertThat(scores.answerRelevancy()).isNull();
        assertThat(scores.warnings()).contains("relevancy:embedding-size-mismatch");
    }

    // ------------------------------------------------------------------
    // context precision / recall
    // ------------------------------------------------------------------

    /**
     * Rank weighting is the point of precision@k: a useful chunk at position 1 must
     * score better than the same chunk at position 3.
     */
    @Test
    void contextPrecisionRewardsUsefulChunksRankedHigher() {
        RagasEvaluator evaluator = evaluatorWithoutEmbeddings();

        noClaims();
        reply("{'verdicts': [{'index':0,'useful':1},{'index':1,'useful':0},{'index':2,'useful':0}]}");
        reply("{'verdicts': [{'claim':'x','supported':1}]}");
        RagasScores topRanked = evaluator.evaluate(
            1L, "q", "ctx", "answer", "reference", List.of("a", "b", "c"));

        replies.clear();
        noClaims();
        reply("{'verdicts': [{'index':0,'useful':0},{'index':1,'useful':0},{'index':2,'useful':1}]}");
        reply("{'verdicts': [{'claim':'x','supported':1}]}");
        RagasScores bottomRanked = evaluator.evaluate(
            1L, "q", "ctx", "answer", "reference", List.of("a", "b", "c"));

        assertThat(topRanked.contextPrecision()).isEqualTo(1.0);
        assertThat(bottomRanked.contextPrecision()).isCloseTo(1.0 / 3.0, within(1e-9));
        assertThat(topRanked.contextPrecision()).isGreaterThan(bottomRanked.contextPrecision());
    }

    @Test
    void contextPrecisionIsZeroWhenNothingRetrievedWasUseful() {
        noClaims();
        reply("{'verdicts': [{'index':0,'useful':0},{'index':1,'useful':0}]}");
        reply("{'verdicts': [{'claim':'x','supported':0}]}");

        RagasScores scores = evaluatorWithoutEmbeddings()
            .evaluate(1L, "q", "ctx", "answer", "reference", List.of("a", "b"));

        assertThat(scores.contextPrecision()).isEqualTo(0.0);
    }

    @Test
    void contextRecallIsSupportedGroundTruthClaimsOverTotal() {
        noClaims();
        reply("{'verdicts': [{'index':0,'useful':1}]}");
        reply("{'verdicts': [{'claim':'a','supported':1},{'claim':'b','supported':0},"
            + "{'claim':'c','supported':1},{'claim':'d','supported':0}]}");

        RagasScores scores = evaluatorWithoutEmbeddings()
            .evaluate(1L, "q", "ctx", "answer", "reference", List.of("a"));

        assertThat(scores.contextRecall()).isEqualTo(0.5);
    }

    /** Reference-backed metrics need ground truth; without it they stay unmeasured. */
    @Test
    void referenceBackedMetricsAreSkippedWithoutGroundTruth() {
        noClaims();

        RagasScores scores = evaluatorWithoutEmbeddings().evaluate(1L, "q", "ctx", "answer");

        assertThat(scores.contextPrecision()).isNull();
        assertThat(scores.contextRecall()).isNull();
    }

    // ------------------------------------------------------------------
    // guards
    // ------------------------------------------------------------------

    @Test
    void blankQuestionOrAnswerIsSkippedWithoutCallingTheJudge() {
        RagasScores scores = evaluatorWithoutEmbeddings().evaluate(1L, "q", "ctx", "   ");

        assertThat(scores.hasAnyScore()).isFalse();
        assertThat(scores.warnings()).contains("skipped:blank-question-or-answer");
    }

    @Test
    void oversizedContextIsTruncatedAndFlagged() {
        props.getEval().setContextCharLimit(10);
        noClaims();

        RagasScores scores = evaluatorWithoutEmbeddings()
            .evaluate(1L, "q", "x".repeat(500), "answer");

        assertThat(scores.warnings()).contains("truncated:context");
    }

    @Test
    void cosineHandlesZeroAndMismatchedVectors() {
        assertThat(RagasEvaluator.cosine(new float[]{0, 0}, new float[]{1, 1})).isZero();
        assertThat(RagasEvaluator.cosine(new float[]{1}, new float[]{1, 1})).isZero();
        assertThat(RagasEvaluator.cosine(null, new float[]{1})).isZero();
        assertThat(RagasEvaluator.cosine(new float[]{1, 1}, new float[]{1, 1}))
            .isCloseTo(1.0, within(1e-9));
    }
}
