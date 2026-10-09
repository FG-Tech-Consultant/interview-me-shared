package com.interviewme.aichat.lc4j.rerank;

import com.interviewme.aichat.service.LlmRouterService;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.output.Response;
import dev.langchain4j.model.scoring.ScoringModel;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spec 053 L-025 (C11) — an LLM used as a cross-encoder, behind LangChain4j's {@link ScoringModel}
 * SPI so {@code ReRankingContentAggregator} can drive it. The prompt, the {@code [i]: score}
 * regex, the batch of 10 and the 500-char truncation are main's {@code ReRankingService}.
 *
 * <p>Scores are shaped so the stock aggregator's stable sort reproduces main's order exactly:
 * <ul>
 *   <li>the first {@value #BATCH} segments get the LLM score (missing index = 0, capped at 10);</li>
 *   <li>segments beyond the batch get {@code -1} (main appends them after the scored batch);</li>
 *   <li>on ANY failure the scores are RRF-order ({@code n, n-1, ...}): the fused order survives
 *       (main's "Re-ranking failed, using RRF order").</li>
 * </ul>
 * One or zero segments are scored without an LLM call (main returned them as-is).
 *
 * <p>The model is {@code router.chatModel(provider, null)}: gated, usage-tracked and fakeable; the
 * provider ({@code ai.rag.rerank-provider}, resolved per call) comes from {@code provider}.
 */
@Slf4j
public class LlmScoringModel implements ScoringModel {

    static final int BATCH = 10;
    static final Pattern SCORE_PATTERN = Pattern.compile("\\[(\\d+)]\\s*[:=]?\\s*(\\d+(?:\\.\\d+)?)");
    static final String SYSTEM_PROMPT = "You are a relevance scoring system. Output only scores, nothing else.";

    private final LlmRouterService router;
    private final Supplier<String> provider;

    public LlmScoringModel(LlmRouterService router, Supplier<String> provider) {
        this.router = router;
        this.provider = provider != null ? provider : () -> null;
    }

    @Override
    public Response<List<Double>> scoreAll(List<TextSegment> segments, String query) {
        int n = segments.size();
        if (n <= 1) {
            return Response.from(n == 0 ? List.of() : List.of(1.0));
        }
        List<TextSegment> batch = segments.subList(0, Math.min(BATCH, n));
        try {
            String reply = router.chatModel(provider.get(), null).chat(ChatRequest.builder()
                    .messages(SystemMessage.from(SYSTEM_PROMPT), UserMessage.from(prompt(query, batch)))
                    .build()).aiMessage().text();
            Map<Integer, Double> scores = parseScores(reply);
            List<Double> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                out.add(i < batch.size() ? scores.getOrDefault(i, 0.0) : -1.0);
            }
            log.info("Re-ranked {} documents, scored {}", n, scores.size());
            return Response.from(out);
        } catch (Exception e) {
            log.warn("Re-ranking failed, using RRF order: {}", e.getMessage());
            return Response.from(rrfOrder(n));
        }
    }

    /** Strictly decreasing scores that keep the incoming (fused) order. */
    public static List<Double> rrfOrder(int n) {
        List<Double> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add((double) (n - i));
        }
        return out;
    }

    static String prompt(String query, List<TextSegment> docs) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("Rate the relevance of each document to the query on a scale of 0-10.\n");
        prompt.append("Query: ").append(query).append("\n\n");
        for (int i = 0; i < docs.size(); i++) {
            String text = docs.get(i).text();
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
        Matcher matcher = SCORE_PATTERN.matcher(response == null ? "" : response);
        while (matcher.find()) {
            scores.put(Integer.parseInt(matcher.group(1)), Math.min(Double.parseDouble(matcher.group(2)), 10.0));
        }
        return scores;
    }
}
