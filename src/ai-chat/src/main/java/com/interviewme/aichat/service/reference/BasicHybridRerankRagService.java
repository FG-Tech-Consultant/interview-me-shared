package com.interviewme.aichat.service.reference;

import com.interviewme.aichat.client.EmbeddingClient;
import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.model.DocumentChunk;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.EmbeddingService;
import com.interviewme.aichat.service.LlmRouterService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

/**
 * REFERENCE IMPLEMENTATION (spec 042) — hybrid RAG with LLM re-ranking in ONE
 * linear, didactic file, written to be shown as code in a talk. The production
 * pipeline lives in {@code HybridRetrievalService} + {@code ReRankingService}
 * (adds parent-child expansion, content_embedding lanes, batching); this class
 * is NOT wired into the chat flow — it exists to be read, and is unit-tested
 * so the slide code is guaranteed to compile and behave.
 */
@Service
@Slf4j
public class BasicHybridRerankRagService {

    /** Constante do paper original de RRF (Cormack et al., 2009). */
    static final int RRF_K = 60;
    private static final double SIMILARITY_THRESHOLD = 0.15;
    private static final Pattern SCORE_PATTERN = Pattern.compile("\\[(\\d+)]\\s*[:=]?\\s*(\\d+(?:\\.\\d+)?)");

    private final DocumentChunkRepository chunkRepository;
    private final EmbeddingClient embeddingClient;
    private final LlmRouterService llmRouter;

    public BasicHybridRerankRagService(DocumentChunkRepository chunkRepository,
                                       @Nullable EmbeddingClient embeddingClient,
                                       LlmRouterService llmRouter) {
        this.chunkRepository = chunkRepository;
        this.embeddingClient = embeddingClient;
        this.llmRouter = llmRouter;
    }

    /** Busca híbrida + re-rank em 4 passos. Retorna os top-K textos mais relevantes. */
    @Transactional(readOnly = true)
    public List<String> retrieve(Long tenantId, String pergunta, int topK) {
        int fetchK = topK * 3; // over-fetch: a fusão precisa de listas maiores que o corte final

        // PASSO 1 — VIA LÉXICA: full-text do Postgres fazendo o papel do BM25.
        // Acha o termo exato ("Kafka", "K8s") que a busca vetorial dilui.
        List<DocumentChunk> lexical = chunkRepository.findByBm25(tenantId, pergunta, fetchK);

        // PASSO 2 — VIA SEMÂNTICA: a pergunta INTEIRA vira 1 vetor de 768 dims
        // e o pgvector ordena por distância de cosseno (operador <=>).
        List<DocumentChunk> semantic = List.of();
        if (embeddingClient != null) {
            float[] vetor = embeddingClient.embed("search_query: " + pergunta);
            semantic = chunkRepository.findByVectorSimilarity(
                tenantId, EmbeddingService.floatArrayToString(vetor), fetchK, SIMILARITY_THRESHOLD);
        }

        // PASSO 3 — FUSÃO RRF: os scores das duas vias são incomparáveis
        // (cosseno 0..1 vs ts_rank sem escala fixa), então usamos só a POSIÇÃO:
        // score(doc) = Σ 1/(60 + posição). Quem aparece bem nas duas listas sobe.
        List<String> candidatos = fuseByRrf(lexical, semantic);

        // PASSO 4 — RE-RANK: o LLM lê pergunta + documento JUNTOS (coisa que o
        // embedding nunca fez: ele comprimiu cada um separadamente) e dá nota
        // 0–10. Reordenamos pela nota; sem notas, a ordem RRF prevalece.
        Map<Integer, Double> notas = scoreWithLlm(tenantId, pergunta, candidatos);
        return IntStream.range(0, candidatos.size()).boxed()
            .sorted(Comparator.comparingDouble((Integer i) -> notas.getOrDefault(i, 0.0)).reversed())
            .limit(topK)
            .map(candidatos::get)
            .toList();
    }

    /** Reciprocal Rank Fusion: soma 1/(k + posição) por lista; ordena pelo total. */
    static List<String> fuseByRrf(List<DocumentChunk> lexical, List<DocumentChunk> semantic) {
        Map<Long, double[]> scoreById = new LinkedHashMap<>();
        Map<Long, String> textById = new LinkedHashMap<>();

        for (int i = 0; i < lexical.size(); i++) {
            DocumentChunk chunk = lexical.get(i);
            textById.putIfAbsent(chunk.getId(), chunk.getChunkText());
            scoreById.computeIfAbsent(chunk.getId(), id -> new double[1])[0] += 1.0 / (RRF_K + i + 1);
        }
        for (int i = 0; i < semantic.size(); i++) {
            DocumentChunk chunk = semantic.get(i);
            textById.putIfAbsent(chunk.getId(), chunk.getChunkText());
            scoreById.computeIfAbsent(chunk.getId(), id -> new double[1])[0] += 1.0 / (RRF_K + i + 1);
        }

        return scoreById.entrySet().stream()
            .sorted(Comparator.comparingDouble((Map.Entry<Long, double[]> e) -> e.getValue()[0]).reversed())
            .map(e -> textById.get(e.getKey()))
            .toList();
    }

    /** Pede ao LLM uma nota 0–10 de relevância por documento; falha → mapa vazio (ordem RRF fica). */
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
            String resposta = llmRouter.completeWithRequest(tenantId,
                    "You are a relevance scoring system. Output only scores, nothing else.",
                    List.of(new LlmChatMessage("user", prompt.toString())))
                .response().content();
            return parseScores(resposta);
        } catch (Exception e) {
            log.warn("Re-rank falhou, mantendo ordem RRF: {}", e.getMessage());
            return Map.of();
        }
    }

    /** Extrai pares "[índice]: nota" da resposta do LLM (nota limitada a 10). */
    static Map<Integer, Double> parseScores(String resposta) {
        Map<Integer, Double> notas = new HashMap<>();
        Matcher matcher = SCORE_PATTERN.matcher(resposta == null ? "" : resposta);
        while (matcher.find()) {
            notas.put(Integer.parseInt(matcher.group(1)),
                      Math.min(Double.parseDouble(matcher.group(2)), 10.0));
        }
        return notas;
    }
}
