package com.interviewme.aichat.service.reference;

import com.interviewme.aichat.lc4j.embedding.NomicPrefixEmbeddingModel;
import com.interviewme.aichat.lc4j.rag.RagQueries;
import com.interviewme.aichat.lc4j.rerank.LlmScoringModel;
import com.interviewme.aichat.lc4j.retrieval.Bm25ContentRetriever;
import com.interviewme.aichat.lc4j.retrieval.DocumentChunkStore;
import com.interviewme.aichat.lc4j.retrieval.TenantFilters;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.LlmRouterService;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.aggregator.ReRankingContentAggregator;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.content.retriever.EmbeddingStoreContentRetriever;
import dev.langchain4j.rag.query.Query;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * REFERENCE IMPLEMENTATION (spec 053 L-027) — the LangChain4j twin of
 * {@link BasicHybridRerankRagService}: the same four steps, written with the framework's pieces so
 * the two can be shown side by side in a talk. Not wired into the chat flow (no Spring bean).
 *
 * <ol>
 *   <li>lexical lane — {@link Bm25ContentRetriever} (Postgres full-text; LangChain4j has no BM25 for pgvector tables);</li>
 *   <li>semantic lane — stock {@link EmbeddingStoreContentRetriever} over {@link DocumentChunkStore}
 *       (query prefix via {@link NomicPrefixEmbeddingModel}, tenant via {@code dynamicFilter});</li>
 *   <li>RRF fusion — inside the stock {@link ReRankingContentAggregator} (k = 60);</li>
 *   <li>re-rank — the same aggregator driven by {@link LlmScoringModel}; a scoring failure keeps the RRF order.</li>
 * </ol>
 */
public class LangChain4jHybridRerankRagService {

    private static final double SIMILARITY_THRESHOLD = 0.15;

    private final DocumentChunkRepository chunkRepository;
    private final DocumentChunkStore chunkStore;
    private final EmbeddingModel embeddingModel;
    private final LlmRouterService llmRouter;

    public LangChain4jHybridRerankRagService(DocumentChunkRepository chunkRepository, EmbeddingModel embeddingModel,
                                             LlmRouterService llmRouter) {
        this.chunkRepository = chunkRepository;
        this.chunkStore = new DocumentChunkStore(chunkRepository);
        this.embeddingModel = embeddingModel;
        this.llmRouter = llmRouter;
    }

    /** Busca híbrida + re-rank. Retorna os top-K textos mais relevantes. */
    public List<String> retrieve(Long tenantId, String pergunta, int topK) {
        int fetchK = topK * 3;
        Query query = RagQueries.query(pergunta, tenantId);

        // PASSO 1 — VIA LÉXICA (full-text do Postgres no papel do BM25)
        ContentRetriever lexical = new Bm25ContentRetriever(Bm25ContentRetriever.Lane.CHUNK, chunkRepository, q -> fetchK);

        // PASSO 2 — VIA SEMÂNTICA (retriever padrão do LangChain4j sobre o nosso store)
        ContentRetriever semantic = EmbeddingStoreContentRetriever.builder()
                .embeddingStore(chunkStore)
                .embeddingModel(NomicPrefixEmbeddingModel.query(embeddingModel))
                .maxResults(fetchK)
                .minScore(SIMILARITY_THRESHOLD)
                .dynamicFilter(TenantFilters.candidateChat())
                .build();

        Map<Query, Collection<List<Content>>> lanes = new LinkedHashMap<>();
        lanes.put(query, List.of(lexical.retrieve(query), semantic.retrieve(query)));

        // PASSOS 3 + 4 — FUSÃO RRF + RE-RANK pelo LLM, no agregador padrão do framework
        List<Content> top = ReRankingContentAggregator.builder()
                .scoringModel(new LlmScoringModel(llmRouter, () -> null))
                .maxResults(topK)
                .build()
                .aggregate(lanes);

        List<String> out = new ArrayList<>(top.size());
        top.forEach(c -> out.add(c.textSegment().text()));
        return out;
    }
}
