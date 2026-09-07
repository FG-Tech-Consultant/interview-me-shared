package com.interviewme.aichat.eval;

import java.util.List;

/**
 * Spec 050 — the outcome of one RAGAS evaluation.
 *
 * <p>Every score is nullable and null means <b>not measured</b>, never zero. The
 * distinction matters: a missing embedding client makes answer relevancy unmeasurable,
 * and recording that as 0.0 would drag every dashboard average toward the floor and
 * look exactly like a quality collapse.
 *
 * <p>Reference-free metrics ({@link #faithfulness}, {@link #answerRelevancy}) can be
 * computed on live traffic. Reference-backed ones ({@link #contextPrecision},
 * {@link #contextRecall}) need a ground-truth answer and so only appear in offline
 * golden-dataset runs.
 */
public record RagasScores(

    /**
     * Share of the answer's atomic claims that the retrieved context supports.
     * This is the real Ragas definition — claim decomposition followed by per-claim
     * entailment — not a model's holistic opinion of its own output.
     */
    Double faithfulness,

    /**
     * Semantic similarity between the original question and questions reverse-generated
     * from the answer. Low means the answer drifted off what was asked, even if every
     * sentence in it is true.
     */
    Double answerRelevancy,

    /** Rank-weighted share of retrieved chunks that were actually useful (needs ground truth). */
    Double contextPrecision,

    /** Share of ground-truth claims the retrieved context covers (needs ground truth). */
    Double contextRecall,

    /** Atomic claims extracted from the answer; the denominator of {@link #faithfulness}. */
    Integer claimsTotal,

    /** Claims the context entails; the numerator of {@link #faithfulness}. */
    Integer claimsSupported,

    /** Judge model actually used, so a score shift caused by swapping judges is visible. */
    String judgeModel,

    /** Non-fatal problems (unparseable judge reply, missing embeddings, truncation). */
    List<String> warnings
) {

    /** Nothing could be measured — the judge was unreachable or every metric was skipped. */
    public static RagasScores empty(String judgeModel, List<String> warnings) {
        return new RagasScores(null, null, null, null, null, null, judgeModel,
            warnings == null ? List.of() : List.copyOf(warnings));
    }

    public boolean hasAnyScore() {
        return faithfulness != null || answerRelevancy != null
            || contextPrecision != null || contextRecall != null;
    }
}
