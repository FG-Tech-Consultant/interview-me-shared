package com.interviewme.aichat.springai.rag;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.query.QueryExpanders;
import com.interviewme.aichat.springai.query.routing.ContentTypeRoutingDocumentRetriever;
import com.interviewme.aichat.springai.rerank.CompressionPostProcessor;
import com.interviewme.aichat.springai.rerank.LlmRerankPostProcessor;
import com.interviewme.aichat.springai.retrieval.ContentEmbeddingVectorStore;
import com.interviewme.aichat.springai.retrieval.DocumentChunkVectorStore;
import com.interviewme.aichat.springai.retrieval.HybridDocumentRetriever;
import com.interviewme.aichat.springai.retrieval.ParentExpansionPostProcessor;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import com.interviewme.aichat.springai.retrieval.RrfDocumentJoiner;
import com.interviewme.aichat.springai.retrieval.TenantFilterExpressions;
import org.springframework.ai.rag.advisor.RetrievalAugmentationAdvisor;
import org.springframework.ai.rag.postretrieval.document.DocumentPostProcessor;
import org.springframework.ai.rag.retrieval.search.DocumentRetriever;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-026 (C12) — one {@link RetrievalAugmentationAdvisor} per {@link RagStrategy},
 * plus the default fallback-chain advisor: the idiomatic, chat-attached form of this branch's
 * RAG, built from the SAME component instances {@link SpringAiRagPipeline} runs.
 *
 * <table>
 *   <tr><th>strategy</th><th>expander</th><th>retriever</th><th>post-processors</th></tr>
 *   <tr><td>SIMPLE</td><td>-</td><td>VectorStoreDocumentRetriever (content rows)</td><td>-</td></tr>
 *   <tr><td>HYBRID</td><td>-</td><td>HybridDocumentRetriever</td><td>parent expansion, top-K cut</td></tr>
 *   <tr><td>HYBRID_RERANK</td><td>-</td><td>hybrid</td><td>parent expansion, LLM re-rank</td></tr>
 *   <tr><td>HYBRID_GRAPH_RERANK</td><td>-</td><td>hybrid</td><td>parent expansion, re-rank, graph</td></tr>
 *   <tr><td>ADVANCED_FULL</td><td>multi-query</td><td>hybrid</td><td>parent expansion, re-rank, graph, compression</td></tr>
 * </table>
 * Every advisor uses {@link RrfDocumentJoiner} and {@link SystemPromptQueryAugmenter} (context
 * to {@code rag_context}, user text unchanged), and a {@link SyncTaskExecutor}: the stock
 * advisor otherwise fans retrieval out to its own thread pool, losing the caller's transaction
 * and the fake-LLM thread-local.
 *
 * <p>Callers attach one with {@code .advisors(registry.advisor(s)).advisors(a ->
 * a.params(AdvisorRegistry.params(tenantId, trace)))}. HyDE has no advisor slot (it is an
 * extra lane, not a query rewrite), so it exists only in {@link SpringAiRagPipeline}.
 *
 * <p>Why {@code RagService} does NOT run {@code advisor.before(..)}: the stock advisor
 * retrieves each expanded query on the executor and collects the results with
 * {@code Collectors.toMap} (a {@code HashMap} keyed by {@code Query}), so the multi-query
 * order main's dedup depends on is lost; and the context must be obtained without a chat
 * call. The pipeline therefore composes these components itself, in main's order.
 */
@Component
public class AdvisorRegistry {

    private final Map<RagStrategy, RetrievalAugmentationAdvisor> advisors;
    private final RetrievalAugmentationAdvisor defaultAdvisor;

    public AdvisorRegistry(AiProperties ai,
                           LlmRouterService router,
                           HybridDocumentRetriever hybrid,
                           ContentEmbeddingVectorStore contentStore,
                           DocumentChunkVectorStore chunkStore,
                           LlmRerankPostProcessor rerank,
                           GraphContextPostProcessor graph,
                           CompressionPostProcessor compression,
                           QueryExpanders expanders,
                           ContentTypeRoutingDocumentRetriever routing,
                           SystemPromptQueryAugmenter augmenter) {
        int topK = ai.getEmbedding().getTopK();
        RrfDocumentJoiner joiner = new RrfDocumentJoiner(topK);
        ParentExpansionPostProcessor parents = new ParentExpansionPostProcessor(chunkStore);
        DocumentPostProcessor tracedRerank = TracingDocumentRetriever.postProcessor("rerank", rerank,
                () -> router.providerLabel(rerank.provider(false)));
        DocumentPostProcessor tracedGraph = TracingDocumentRetriever.postProcessor("graph", graph, null);
        DocumentPostProcessor tracedCompression = TracingDocumentRetriever.postProcessor("compression", compression,
                router::defaultProviderLabel);
        DocumentPostProcessor cut = (q, docs) -> docs.size() > topK ? new ArrayList<>(docs.subList(0, topK)) : docs;
        DocumentRetriever simple = new TracingDocumentRetriever("vector", VectorStoreDocumentRetriever.builder()
                .vectorStore(contentStore)
                .topK(topK)
                .similarityThreshold(ai.getEmbedding().getSimilarityThreshold())
                .build(), null);

        Map<RagStrategy, RetrievalAugmentationAdvisor> m = new EnumMap<>(RagStrategy.class);
        m.put(RagStrategy.SIMPLE, build(simple, joiner, augmenter, null, List.of()));
        m.put(RagStrategy.HYBRID, build(hybrid, joiner, augmenter, null, List.of(parents, cut)));
        m.put(RagStrategy.HYBRID_RERANK, build(hybrid, joiner, augmenter, null, List.of(parents, tracedRerank)));
        m.put(RagStrategy.HYBRID_GRAPH_RERANK, build(hybrid, joiner, augmenter, null,
                List.of(parents, tracedRerank, tracedGraph)));
        m.put(RagStrategy.ADVANCED_FULL, build(hybrid, joiner, augmenter,
                TracingDocumentRetriever.queryExpander(
                        query -> expanders.multiQuery(RagQueryContext.tenant(query)).expand(query),
                        router::defaultProviderLabel),
                List.of(parents, tracedRerank, tracedGraph, tracedCompression)));
        this.advisors = Collections.unmodifiableMap(m);

        Map<String, DocumentRetriever> chain = new LinkedHashMap<>();
        chain.put(ai.getRag().isRerankEnabled() ? "HYBRID_RERANK" : "HYBRID", hybrid);
        if (routing.enabled()) {
            chain.put("QUERY_ROUTING", routing);
        }
        chain.put("SIMPLE", simple);
        List<DocumentPostProcessor> defaultPost = new ArrayList<>();
        defaultPost.add(parents);
        defaultPost.add(ai.getRag().isRerankEnabled() ? tracedRerank : cut);
        defaultPost.add(tracedGraph);
        this.defaultAdvisor = build(new FallbackDocumentRetriever(chain), joiner, augmenter, null, defaultPost);
    }

    public RetrievalAugmentationAdvisor advisor(RagStrategy strategy) {
        return advisors.get(strategy);
    }

    /** The default visitor chain (hybrid + graph, falling back to routing / simple vector). */
    public RetrievalAugmentationAdvisor defaultAdvisor() {
        return defaultAdvisor;
    }

    public Map<RagStrategy, RetrievalAugmentationAdvisor> all() {
        return advisors;
    }

    /** Advisor params for one turn: tenant, candidate-chat filter, fused top-K and (optional) trace. */
    public static Map<String, Object> params(long tenantId, int fusedK, @Nullable RagTrace trace) {
        Map<String, Object> p = new HashMap<>(RagQueryContext.of(tenantId, fusedK, trace));
        p.put(VectorStoreDocumentRetriever.FILTER_EXPRESSION, TenantFilterExpressions.candidateChat(tenantId));
        return p;
    }

    private static RetrievalAugmentationAdvisor build(DocumentRetriever retriever, RrfDocumentJoiner joiner,
                                                      SystemPromptQueryAugmenter augmenter,
                                                      @Nullable org.springframework.ai.rag.preretrieval.query.expansion.QueryExpander expander,
                                                      List<DocumentPostProcessor> post) {
        RetrievalAugmentationAdvisor.Builder b = RetrievalAugmentationAdvisor.builder()
                .documentRetriever(retriever)
                .documentJoiner(joiner)
                .documentPostProcessors(post)
                .queryAugmenter(augmenter)
                .taskExecutor(new SyncTaskExecutor());
        if (expander != null) b.queryExpander(expander);
        return b.build();
    }
}
