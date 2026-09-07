package com.interviewme.aichat.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewme.aichat.client.EmbeddingClient;
import com.interviewme.aichat.config.AiProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Spec 050 — RAGAS metrics computed the way the paper defines them.
 *
 * <p>What this replaces: a single fixed prompt that asked one model for three numbers
 * on a 0–1 scale, parsed back with a regex. That produced a score, but not a
 * measurement — a holistic self-rating clusters in a narrow band (typically 0.8–0.9)
 * regardless of actual quality, which is why the spec 043 data never discriminated
 * between retrieval strategies despite being collected on every message.
 *
 * <p>The four metrics here decompose the judgement instead:
 *
 * <table>
 *   <tr><th>Metric</th><th>Method</th><th>Needs ground truth</th></tr>
 *   <tr><td>faithfulness</td><td>split answer into atomic claims, entail each against context</td><td>no</td></tr>
 *   <tr><td>answerRelevancy</td><td>reverse-generate questions from the answer, embed, cosine</td><td>no</td></tr>
 *   <tr><td>contextPrecision</td><td>rank-weighted usefulness of each retrieved chunk</td><td>yes</td></tr>
 *   <tr><td>contextRecall</td><td>share of ground-truth claims the context covers</td><td>yes</td></tr>
 * </table>
 *
 * <p>Cost: faithfulness is 2 judge calls, relevancy 1 call plus embeddings, and each
 * reference-backed metric 1 call. Grading every live message would multiply chat spend,
 * so online use is sampled via {@code ai.eval.sampling-rate}; offline golden-dataset
 * runs score every case.
 *
 * <p>Every metric degrades to {@code null} — meaning "not measured" — rather than to a
 * number. A judge failure must never look like a quality signal.
 */
@Service
@Slf4j
public class RagasEvaluator {

    private final JudgeClient judge;
    private final AiProperties aiProperties;
    private final EmbeddingClient embeddingClient;

    public RagasEvaluator(JudgeClient judge,
                          AiProperties aiProperties,
                          @Nullable EmbeddingClient embeddingClient) {
        this.judge = judge;
        this.aiProperties = aiProperties;
        this.embeddingClient = embeddingClient;
    }

    /**
     * Reference-free evaluation, safe for live traffic: faithfulness + answer relevancy.
     */
    public RagasScores evaluate(Long tenantId, String question, String context, String answer) {
        return evaluate(tenantId, question, context, answer, null, List.of());
    }

    /**
     * Full evaluation. Supplying {@code groundTruth} additionally enables context
     * precision and recall; {@code retrievedChunks} enables per-chunk precision.
     *
     * @param groundTruth    reference answer from the golden dataset, or null
     * @param retrievedChunks individual retrieved passages in rank order (may be empty)
     */
    public RagasScores evaluate(Long tenantId, String question, String context, String answer,
                                @Nullable String groundTruth, List<String> retrievedChunks) {
        List<String> warnings = new ArrayList<>();
        AiProperties.EvalConfig cfg = aiProperties.getEval();

        if (isBlank(question) || isBlank(answer)) {
            warnings.add("skipped:blank-question-or-answer");
            return RagasScores.empty(judge.judgeModel(), warnings);
        }
        String boundedContext = truncate(context, cfg.getContextCharLimit(), warnings, "context");
        String boundedAnswer = truncate(answer, cfg.getAnswerCharLimit(), warnings, "answer");

        Faithfulness faith = faithfulness(tenantId, boundedContext, boundedAnswer, warnings);
        Double relevancy = answerRelevancy(tenantId, question, boundedAnswer, warnings);

        Double precision = null;
        Double recall = null;
        if (!isBlank(groundTruth)) {
            precision = contextPrecision(tenantId, question, groundTruth, retrievedChunks, warnings);
            recall = contextRecall(tenantId, groundTruth, boundedContext, warnings);
        }

        return new RagasScores(
            faith.score(), relevancy, precision, recall,
            faith.total(), faith.supported(),
            judge.judgeModel(), List.copyOf(warnings));
    }

    // ------------------------------------------------------------------
    // Faithfulness — claim decomposition + entailment
    // ------------------------------------------------------------------

    /** Result of the two-call faithfulness pass. All fields null when unmeasurable. */
    record Faithfulness(Double score, Integer total, Integer supported) {
        static final Faithfulness NOT_MEASURED = new Faithfulness(null, null, null);
    }

    private static final String CLAIMS_SYSTEM = """
        You split an answer into atomic factual claims.

        An atomic claim states exactly one verifiable fact and is understandable on its \
        own (resolve every pronoun). Ignore greetings, questions back to the user, \
        hedges, and offers to help further — those assert nothing.

        Reply with ONLY this JSON, no prose:
        {"claims": ["claim one", "claim two"]}

        If the answer makes no verifiable claim at all, reply {"claims": []}.""";

    private static final String ENTAILMENT_SYSTEM = """
        You decide whether a CONTEXT supports each CLAIM.

        For each claim return a verdict:
          1 — the context directly states or clearly implies the claim
          0 — the context does not support it, or contradicts it

        Judge ONLY against the context. A claim that is true in the world but absent \
        from the context is 0: that is the hallucination this metric exists to catch.

        Reply with ONLY this JSON, no prose, one entry per claim in the given order:
        {"verdicts": [{"index": 0, "verdict": 1, "reason": "short"}]}""";

    private Faithfulness faithfulness(Long tenantId, String context, String answer,
                                      List<String> warnings) {
        if (isBlank(context)) {
            warnings.add("faithfulness:no-context");
            return Faithfulness.NOT_MEASURED;
        }
        List<String> claims = extractClaims(tenantId, answer, warnings);
        if (claims == null) {
            return Faithfulness.NOT_MEASURED;
        }
        if (claims.isEmpty()) {
            // A pure refusal or a "how can I help?" turn asserts nothing, so there is
            // nothing to be unfaithful about. Scoring it 1.0 would let a wall of
            // refusals look like perfect quality; leave it unmeasured.
            warnings.add("faithfulness:no-claims");
            return new Faithfulness(null, 0, 0);
        }

        JsonNode root = judge.askJson(tenantId, ENTAILMENT_SYSTEM,
            "CONTEXT:\n" + context + "\n\nCLAIMS:\n" + numbered(claims));
        if (root == null) {
            warnings.add("faithfulness:judge-unparseable");
            return Faithfulness.NOT_MEASURED;
        }
        JsonNode verdicts = root.path("verdicts");
        if (!verdicts.isArray() || verdicts.isEmpty()) {
            warnings.add("faithfulness:no-verdicts");
            return Faithfulness.NOT_MEASURED;
        }
        int supported = 0;
        int counted = 0;
        for (JsonNode v : verdicts) {
            if (counted >= claims.size()) {
                break; // judge returned more verdicts than claims — ignore the surplus
            }
            counted++;
            if (v.path("verdict").asInt(0) == 1) {
                supported++;
            }
        }
        if (counted < claims.size()) {
            // Missing verdicts count as unsupported: an incomplete grading must not be
            // able to raise the score by shrinking the denominator.
            warnings.add("faithfulness:partial-verdicts:" + counted + "/" + claims.size());
        }
        double score = (double) supported / claims.size();
        return new Faithfulness(score, claims.size(), supported);
    }

    private List<String> extractClaims(Long tenantId, String answer, List<String> warnings) {
        JsonNode root = judge.askJson(tenantId, CLAIMS_SYSTEM, "ANSWER:\n" + answer);
        if (root == null) {
            warnings.add("claims:judge-unparseable");
            return null;
        }
        JsonNode arr = root.path("claims");
        if (!arr.isArray()) {
            warnings.add("claims:malformed");
            return null;
        }
        int max = Math.max(1, aiProperties.getEval().getMaxClaims());
        List<String> claims = new ArrayList<>();
        for (JsonNode c : arr) {
            String text = c.asText(null);
            if (text != null && !text.isBlank()) {
                claims.add(text.trim());
            }
            if (claims.size() >= max) {
                warnings.add("claims:capped-at:" + max);
                break;
            }
        }
        return claims;
    }

    // ------------------------------------------------------------------
    // Answer relevancy — reverse question generation + embedding cosine
    // ------------------------------------------------------------------

    private static final String REVERSE_QUESTION_SYSTEM = """
        Given an ANSWER, write the questions it most directly answers.

        Write each question as a user would actually ask it. Base them only on what the \
        answer says — do not invent topics it does not cover.

        Reply with ONLY this JSON, no prose:
        {"questions": ["...", "..."]}""";

    private Double answerRelevancy(Long tenantId, String question, String answer,
                                   List<String> warnings) {
        if (embeddingClient == null) {
            warnings.add("relevancy:no-embedding-client");
            return null;
        }
        int wanted = Math.max(1, aiProperties.getEval().getRelevancyQuestions());
        JsonNode root = judge.askJson(tenantId, REVERSE_QUESTION_SYSTEM,
            "Write exactly " + wanted + " questions.\n\nANSWER:\n" + answer);
        if (root == null) {
            warnings.add("relevancy:judge-unparseable");
            return null;
        }
        List<String> generated = new ArrayList<>();
        for (JsonNode q : root.path("questions")) {
            String text = q.asText(null);
            if (text != null && !text.isBlank()) {
                generated.add(text.trim());
            }
        }
        if (generated.isEmpty()) {
            warnings.add("relevancy:no-questions");
            return null;
        }

        try {
            List<String> toEmbed = new ArrayList<>();
            toEmbed.add(question);
            toEmbed.addAll(generated);
            List<float[]> vectors = embeddingClient.embedBatch(toEmbed);
            if (vectors == null || vectors.size() != toEmbed.size()) {
                warnings.add("relevancy:embedding-size-mismatch");
                return null;
            }
            float[] original = vectors.get(0);
            double sum = 0;
            for (int i = 1; i < vectors.size(); i++) {
                sum += cosine(original, vectors.get(i));
            }
            // Cosine can go slightly negative; relevancy is reported on [0,1].
            return clamp01(sum / generated.size());
        } catch (Exception e) {
            warnings.add("relevancy:embedding-failed");
            log.debug("answer relevancy embedding failed: {}", e.toString());
            return null;
        }
    }

    // ------------------------------------------------------------------
    // Context precision / recall — reference-backed, offline only
    // ------------------------------------------------------------------

    private static final String PRECISION_SYSTEM = """
        You decide which retrieved passages were USEFUL for producing the reference answer.

        A passage is useful (1) if it contributes at least one fact the reference answer \
        relies on. A passage that is merely on-topic but contributes nothing is 0.

        Reply with ONLY this JSON, no prose, one entry per passage in the given order:
        {"verdicts": [{"index": 0, "useful": 1}]}""";

    /**
     * Rank-weighted precision@k, as Ragas defines it: mean of precision@i over the
     * positions that held a useful passage. Rank weighting is the point — a pipeline
     * that puts the useful chunk first is better than one that buries it at position
     * ten, and flat precision cannot tell those apart.
     */
    private Double contextPrecision(Long tenantId, String question, String groundTruth,
                                    List<String> chunks, List<String> warnings) {
        if (chunks == null || chunks.isEmpty()) {
            warnings.add("precision:no-chunks");
            return null;
        }
        StringBuilder sb = new StringBuilder();
        sb.append("QUESTION:\n").append(question)
          .append("\n\nREFERENCE ANSWER:\n").append(groundTruth)
          .append("\n\nPASSAGES:\n");
        for (int i = 0; i < chunks.size(); i++) {
            sb.append('[').append(i).append("] ").append(truncate(chunks.get(i), 1_000)).append('\n');
        }

        JsonNode root = judge.askJson(tenantId, PRECISION_SYSTEM, sb.toString());
        if (root == null) {
            warnings.add("precision:judge-unparseable");
            return null;
        }
        JsonNode verdicts = root.path("verdicts");
        if (!verdicts.isArray() || verdicts.isEmpty()) {
            warnings.add("precision:no-verdicts");
            return null;
        }

        int usefulSoFar = 0;
        double precisionSum = 0;
        int position = 0;
        for (JsonNode v : verdicts) {
            if (position >= chunks.size()) {
                break;
            }
            position++;
            if (v.path("useful").asInt(0) == 1) {
                usefulSoFar++;
                precisionSum += (double) usefulSoFar / position;
            }
        }
        if (usefulSoFar == 0) {
            return 0.0; // measured, and genuinely zero: nothing retrieved was useful
        }
        return clamp01(precisionSum / usefulSoFar);
    }

    private static final String RECALL_SYSTEM = """
        You decide how much of a REFERENCE ANSWER the CONTEXT covers.

        Split the reference answer into atomic claims, then for each claim decide \
        whether the context supports it (1) or not (0).

        Reply with ONLY this JSON, no prose:
        {"verdicts": [{"claim": "...", "supported": 1}]}""";

    private Double contextRecall(Long tenantId, String groundTruth, String context,
                                 List<String> warnings) {
        if (isBlank(context)) {
            warnings.add("recall:no-context");
            return null;
        }
        JsonNode root = judge.askJson(tenantId, RECALL_SYSTEM,
            "CONTEXT:\n" + context + "\n\nREFERENCE ANSWER:\n" + groundTruth);
        if (root == null) {
            warnings.add("recall:judge-unparseable");
            return null;
        }
        JsonNode verdicts = root.path("verdicts");
        if (!verdicts.isArray() || verdicts.isEmpty()) {
            warnings.add("recall:no-verdicts");
            return null;
        }
        int total = 0;
        int supported = 0;
        for (JsonNode v : verdicts) {
            total++;
            if (v.path("supported").asInt(0) == 1) {
                supported++;
            }
        }
        return total == 0 ? null : clamp01((double) supported / total);
    }

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    static double cosine(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length || a.length == 0) {
            return 0;
        }
        double dot = 0;
        double normA = 0;
        double normB = 0;
        for (int i = 0; i < a.length; i++) {
            dot += (double) a[i] * b[i];
            normA += (double) a[i] * a[i];
            normB += (double) b[i] * b[i];
        }
        if (normA == 0 || normB == 0) {
            return 0;
        }
        return dot / (Math.sqrt(normA) * Math.sqrt(normB));
    }

    private static double clamp01(double v) {
        if (Double.isNaN(v)) {
            return 0;
        }
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static String numbered(List<String> items) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            sb.append('[').append(i).append("] ").append(items.get(i)).append('\n');
        }
        return sb.toString();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    private static String truncate(String s, int max, List<String> warnings, String label) {
        if (s != null && s.length() > max) {
            warnings.add("truncated:" + label);
        }
        return truncate(s, max);
    }
}
