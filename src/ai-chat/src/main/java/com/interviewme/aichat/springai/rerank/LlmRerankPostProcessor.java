package com.interviewme.aichat.springai.rerank;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.springai.rag.RagSideCalls;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.postretrieval.document.DocumentPostProcessor;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spec 053 S-025 (C11) — LLM re-ranking as a {@link DocumentPostProcessor}. Spring AI 1.1 has
 * no re-ranker (and no {@code ScoringModel} SPI), so this is main's {@code ReRankingService}
 * on the routed client: same prompt text, same {@code [i]: score} regex (scores capped at 10),
 * same batch of 10 (500-char excerpts), same provider choice ({@code ai.rag.rerank-provider},
 * else the default) and the same failure rule — any error keeps the fused (RRF) order.
 *
 * <p>Inside an advisor the provider comes from {@link #RERANK_PROVIDER} in the query context
 * (the pipeline sets it per turn; test mode may force the default model) and the cut from
 * {@code ai.embedding.top-k}.
 */
@Component
@Slf4j
public class LlmRerankPostProcessor implements DocumentPostProcessor {

    /** Query-context key: provider for the scoring call. */
    public static final String RERANK_PROVIDER = "rag_rerank_provider";

    static final int RERANK_BATCH_SIZE = 10;
    static final Pattern SCORE_PATTERN = Pattern.compile("\\[(\\d+)]\\s*[:=]?\\s*(\\d+(?:\\.\\d+)?)");
    static final String SYSTEM_PROMPT = "You are a relevance scoring system. Output only scores, nothing else.";

    private final RagSideCalls calls;
    private final LlmRouterService router;
    private final AiProperties aiProperties;

    public LlmRerankPostProcessor(RagSideCalls calls, LlmRouterService router, AiProperties aiProperties) {
        this.calls = calls;
        this.router = router;
        this.aiProperties = aiProperties;
    }

    /** Main's provider rule: the fast rerank provider when it has a model, else the default answer provider. */
    public String provider(boolean rerankOnDefault) {
        if (rerankOnDefault) return aiProperties.getDefaultProvider();
        String p = aiProperties.getRag().getRerankProvider();
        return (p != null && !p.isBlank() && router.hasProvider(p)) ? p : aiProperties.getDefaultProvider();
    }

    @Override
    public List<Document> process(Query query, List<Document> documents) {
        Long tenantId = query.context().get(RagQueryContext.TENANT_ID) instanceof Number n ? n.longValue() : null;
        String provider = query.context().get(RERANK_PROVIDER) instanceof String s ? s : provider(false);
        return rerank(tenantId, query.text(), documents, aiProperties.getEmbedding().getTopK(), provider);
    }

    /** Re-ranks {@code candidates}; returns at most {@code topK}. */
    public List<Document> rerank(@Nullable Long tenantId, String query, List<Document> candidates, int topK,
                                 @Nullable String provider) {
        if (candidates.size() <= 1) {
            return candidates;
        }
        List<Document> batch = new ArrayList<>(candidates.subList(0, Math.min(RERANK_BATCH_SIZE, candidates.size())));
        try {
            Map<Integer, Double> scores = parseScores(calls.call(tenantId, provider, SYSTEM_PROMPT, prompt(query, batch)));
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < batch.size(); i++) order.add(i);
            // Stable: equal (or missing = 0) scores keep the fused order.
            order.sort((a, b) -> Double.compare(scores.getOrDefault(b, 0.0), scores.getOrDefault(a, 0.0)));
            List<Document> reranked = new ArrayList<>(candidates.size());
            for (int i : order) reranked.add(batch.get(i));
            if (candidates.size() > RERANK_BATCH_SIZE) {
                reranked.addAll(candidates.subList(RERANK_BATCH_SIZE, candidates.size()));
            }
            log.info("Re-ranked {} documents for tenantId={}, returning top {}", batch.size(), tenantId, topK);
            return reranked.size() > topK ? new ArrayList<>(reranked.subList(0, topK)) : reranked;
        } catch (Exception e) {
            log.warn("Re-ranking failed, using RRF order: {}", e.getMessage());
            return candidates.size() > topK ? new ArrayList<>(candidates.subList(0, topK)) : new ArrayList<>(candidates);
        }
    }

    static String prompt(String query, List<Document> docs) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("Rate the relevance of each document to the query on a scale of 0-10.\n");
        prompt.append("Query: ").append(query).append("\n\n");
        for (int i = 0; i < docs.size(); i++) {
            String text = docs.get(i).getText();
            if (text.length() > 500) {
                text = text.substring(0, 500) + "...";
            }
            prompt.append("[").append(i).append("] ").append(text).append("\n\n");
        }
        prompt.append("Respond with ONLY the scores in format: [index]: score\n");
        prompt.append("Example: [0]: 8.5\n[1]: 3.2\n");
        return prompt.toString();
    }

    static Map<Integer, Double> parseScores(String response) {
        Map<Integer, Double> scores = new HashMap<>();
        Matcher matcher = SCORE_PATTERN.matcher(response);
        while (matcher.find()) {
            scores.put(Integer.parseInt(matcher.group(1)), Math.min(Double.parseDouble(matcher.group(2)), 10.0));
        }
        return scores;
    }
}
