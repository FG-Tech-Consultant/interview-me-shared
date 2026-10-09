package com.interviewme.aichat.service.reference;

import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.EmbeddingService;
import com.interviewme.aichat.service.LlmRouterService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.join.DocumentJoiner;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * REFERENCE IMPLEMENTATION (Spec 053 S-027) — the Spring AI twin of
 * {@link BasicHybridRerankRagService}: the same four didactic steps in one file, written with
 * Spring AI's RAG vocabulary so the two can be shown side by side. Not wired into the chat
 * flow; unit-tested with the same fixture and the same expected order.
 *
 * <ol>
 *   <li>lexical lane — a {@link DocumentRetriever} over Postgres full text (Spring AI has no
 *       BM25 retriever);</li>
 *   <li>semantic lane — a {@link DocumentRetriever} that embeds the question with the
 *       {@link EmbeddingModel} ({@code search_query:} prefix) and asks pgvector;</li>
 *   <li>fusion — a {@link DocumentJoiner} doing Reciprocal Rank Fusion (Spring AI ships only
 *       a concatenating joiner);</li>
 *   <li>re-rank — one {@code ChatClient} call that scores every candidate 0–10; no scores →
 *       the RRF order stands.</li>
 * </ol>
 */
@Service
@Slf4j
public class SpringAiHybridRerankRagService {

    static final int RRF_K = 60;
    private static final double SIMILARITY_THRESHOLD = 0.15;
    private static final Pattern SCORE_PATTERN = Pattern.compile("\\[(\\d+)]\\s*[:=]?\\s*(\\d+(?:\\.\\d+)?)");

    private final DocumentChunkRepository chunkRepository;
    @Nullable
    private final EmbeddingModel embeddingModel;
    private final LlmRouterService llmRouter;

    public SpringAiHybridRerankRagService(DocumentChunkRepository chunkRepository,
                                          @Nullable EmbeddingModel embeddingModel,
                                          LlmRouterService llmRouter) {
        this.chunkRepository = chunkRepository;
        this.embeddingModel = embeddingModel;
        this.llmRouter = llmRouter;
    }

    /** Hybrid search + re-rank in 4 steps. Returns the top-K most relevant texts. */
    @Transactional(readOnly = true)
    public List<String> retrieve(Long tenantId, String pergunta, int topK) {
        int fetchK = topK * 3;
        Query query = new Query(pergunta);

        // STEP 1 — LEXICAL LANE: Postgres full text standing in for BM25.
        DocumentRetriever lexical = q -> toDocuments(chunkRepository.findByBm25(tenantId, q.text(), fetchK));

        // STEP 2 — SEMANTIC LANE: the whole question becomes one 768-d vector.
        DocumentRetriever semantic = q -> embeddingModel == null ? List.of()
                : toDocuments(chunkRepository.findByVectorSimilarity(tenantId,
                        EmbeddingService.floatArrayToString(embeddingModel.embed("search_query: " + q.text())),
                        fetchK, SIMILARITY_THRESHOLD));

        // STEP 3 — RRF FUSION: only the POSITION counts, score(doc) = Σ 1/(60 + position).
        Map<Query, List<List<Document>>> lanes = Map.of(query, List.of(lexical.retrieve(query), semantic.retrieve(query)));
        List<String> candidatos = RRF.join(lanes).stream().map(Document::getText).toList();

        // STEP 4 — RE-RANK: the LLM reads question + document TOGETHER and scores 0–10.
        Map<Integer, Double> notas = scoreWithLlm(tenantId, pergunta, candidatos);
        return IntStream.range(0, candidatos.size()).boxed()
                .sorted(Comparator.comparingDouble((Integer i) -> notas.getOrDefault(i, 0.0)).reversed())
                .limit(topK)
                .map(candidatos::get)
                .toList();
    }

    /** Reciprocal Rank Fusion over every lane of every query; ties keep first-seen order. */
    static final DocumentJoiner RRF = documentsForQuery -> {
        Map<String, double[]> scoreById = new LinkedHashMap<>();
        Map<String, Document> docById = new LinkedHashMap<>();
        for (List<List<Document>> lanes : documentsForQuery.values()) {
            for (List<Document> lane : lanes) {
                for (int i = 0; i < lane.size(); i++) {
                    Document d = lane.get(i);
                    docById.putIfAbsent(d.getId(), d);
                    scoreById.computeIfAbsent(d.getId(), id -> new double[1])[0] += 1.0 / (RRF_K + i + 1);
                }
            }
        }
        return scoreById.entrySet().stream()
                .sorted(Comparator.comparingDouble((Map.Entry<String, double[]> e) -> e.getValue()[0]).reversed())
                .map(e -> docById.get(e.getKey()))
                .toList();
    };

    static List<String> fuseByRrf(List<DocumentChunk> lexical, List<DocumentChunk> semantic) {
        Query q = new Query("rrf");
        return RRF.join(Map.of(q, List.of(toDocuments(lexical), toDocuments(semantic)))).stream()
                .map(Document::getText).toList();
    }

    private static List<Document> toDocuments(List<DocumentChunk> chunks) {
        List<Document> out = new ArrayList<>(chunks.size());
        for (DocumentChunk c : chunks) {
            out.add(Document.builder().id("chunk:" + c.getId()).text(c.getChunkText()).build());
        }
        return out;
    }

    /** Asks the LLM for a 0–10 relevance score per document; failure → empty map (RRF order stands). */
    private Map<Integer, Double> scoreWithLlm(Long tenantId, String pergunta, List<String> docs) {
        if (docs.size() <= 1) {
            return Map.of();
        }
        StringBuilder prompt = new StringBuilder()
                .append("Rate the relevance of each document to the query on a scale of 0-10.\n")
                .append("Query: ").append(pergunta).append("\n\n");
        for (int i = 0; i < docs.size(); i++) {
            String texto = docs.get(i);
            prompt.append("[").append(i).append("] ")
                    .append(texto.length() > 500 ? texto.substring(0, 500) + "..." : texto)
                    .append("\n\n");
        }
        prompt.append("Respond with ONLY the scores, one per line, in the format [index]: score");

        try {
            String resposta = llmRouter.chatClient(null, null).prompt()
                    .system("You are a relevance scoring system. Output only scores, nothing else.")
                    .user(prompt.toString())
                    .advisors(a -> a.params(com.interviewme.aichat.springai.routing.LlmAdvisorContext
                            .params(tenantId, null, null, null)))
                    .call()
                    .content();
            return parseScores(resposta);
        } catch (Exception e) {
            log.warn("Re-rank falhou, mantendo ordem RRF: {}", e.getMessage());
            return Map.of();
        }
    }

    /** Extracts "[index]: score" pairs from the reply (score capped at 10). */
    static Map<Integer, Double> parseScores(String resposta) {
        Map<Integer, Double> notas = new HashMap<>();
        Matcher matcher = SCORE_PATTERN.matcher(resposta == null ? "" : resposta);
        while (matcher.find()) {
            notas.put(Integer.parseInt(matcher.group(1)), Math.min(Double.parseDouble(matcher.group(2)), 10.0));
        }
        return notas;
    }
}
