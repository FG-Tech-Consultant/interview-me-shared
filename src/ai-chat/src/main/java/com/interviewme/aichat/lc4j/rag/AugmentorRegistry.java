package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.lc4j.embedding.NomicPrefixEmbeddingModel;
import com.interviewme.aichat.lc4j.query.HydeQueryTransformer;
import com.interviewme.aichat.lc4j.query.QueryTransformers;
import com.interviewme.aichat.lc4j.query.routing.ProfileQueryRouter;
import com.interviewme.aichat.lc4j.rerank.CompressingContentAggregator;
import com.interviewme.aichat.lc4j.rerank.LlmScoringModel;
import com.interviewme.aichat.lc4j.retrieval.Bm25ContentRetriever;
import com.interviewme.aichat.lc4j.retrieval.ContentEmbeddingStore;
import com.interviewme.aichat.lc4j.retrieval.DocumentChunkStore;
import com.interviewme.aichat.lc4j.retrieval.TenantFilters;
import com.interviewme.aichat.model.ContentType;
import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.GraphRagService;
import com.interviewme.aichat.service.LlmRouterService;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.AugmentationResult;
import dev.langchain4j.rag.DefaultRetrievalAugmentor;
import dev.langchain4j.rag.RetrievalAugmentor;
import dev.langchain4j.rag.content.aggregator.ContentAggregator;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.injector.ContentInjector;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.content.retriever.EmbeddingStoreContentRetriever;
import dev.langchain4j.rag.query.router.DefaultQueryRouter;
import dev.langchain4j.rag.query.router.QueryRouter;
import dev.langchain4j.store.embedding.EmbeddingStore;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Supplier;

/**
 * Spec 053 L-026 (C12) — one stock {@link DefaultRetrievalAugmentor} per retrieval strategy, built
 * once from the store adapters and retrievers:
 *
 * <table>
 *   <tr><th>strategy</th><th>query transformer</th><th>router → retrievers</th><th>aggregator</th><th>injector</th></tr>
 *   <tr><td>SIMPLE</td><td>—</td><td>vector content_embedding</td><td>concatenate</td><td>blocks</td></tr>
 *   <tr><td>HYBRID(_RERANK)</td><td>—</td><td>4 lanes (BM25 chunk/ce, vector chunk/ce)</td><td>RRF (+ LLM re-rank)</td><td>blocks</td></tr>
 *   <tr><td>HYBRID_GRAPH(_RERANK)</td><td>—</td><td>4 lanes</td><td>RRF (+ LLM re-rank)</td><td>blocks + graph</td></tr>
 *   <tr><td>ADVANCED_FULL</td><td>multi-query + HyDE</td><td>4 lanes; HyDE passage → vector ce (DOCUMENT prefix)</td><td>RRF + re-rank + compression</td><td>blocks + graph</td></tr>
 *   <tr><td>QUERY_ROUTING</td><td>—</td><td>LLM router → 7 per-type retrievers</td><td>concatenate</td><td>blocks</td></tr>
 * </table>
 *
 * <p>Every augmentor runs on the caller's thread (direct executor): the trace, the LLM attribution
 * scope and the transaction are thread-bound. Per-call knobs (test-mode options, the re-rank
 * provider) are read from {@link RagRun}; the tenant from the query's invocation parameters.
 */
@Slf4j
public final class AugmentorRegistry {

    /** Run retrievers on the calling thread. */
    static final Executor DIRECT = Runnable::run;

    private final AiProperties ai;
    private final LlmRouterService router;
    private final DocumentChunkStore chunkStore;
    private final ContentEmbeddingStore ceStore;
    private final DocumentChunkRepository chunkRepository;
    private final EmbeddingModel queryEmbedder;
    private final EmbeddingModel documentEmbedder;
    private final RagContextRenderer renderer;

    private final Map<RagStrategy, RetrievalAugmentor> byStrategy = new EnumMap<>(RagStrategy.class);
    private final RetrievalAugmentor hybridGraph;
    private final RetrievalAugmentor queryRouting;

    /**
     * @param embeddingModel the raw platform embedding model, or {@code null} (no vector lanes;
     *                       SIMPLE returns the sentinel, as on main without an embedding client)
     * @param queryRouter    the QUERY_ROUTING router, or {@code null} (fallback skips it, as on main)
     */
    public AugmentorRegistry(AiProperties ai, LlmRouterService router, GraphRagService graph,
                             ContentEmbeddingStore ceStore, DocumentChunkStore chunkStore,
                             DocumentChunkRepository chunkRepository, EmbeddingModel embeddingModel,
                             ProfileQueryRouter queryRouter) {
        this.ai = ai;
        this.router = router;
        this.ceStore = ceStore;
        this.chunkStore = chunkStore;
        this.chunkRepository = chunkRepository;
        this.queryEmbedder = embeddingModel == null ? null
                : new RunScopedEmbeddingModel(NomicPrefixEmbeddingModel.query(embeddingModel), "query");
        this.documentEmbedder = embeddingModel == null ? null
                : new RunScopedEmbeddingModel(NomicPrefixEmbeddingModel.document(embeddingModel), "document");
        this.renderer = new RagContextRenderer(graph);

        byStrategy.put(RagStrategy.SIMPLE, simple());
        byStrategy.put(RagStrategy.HYBRID, hybrid(false, false));
        byStrategy.put(RagStrategy.HYBRID_RERANK, hybrid(true, false));
        byStrategy.put(RagStrategy.HYBRID_GRAPH_RERANK, hybrid(true, true));
        byStrategy.put(RagStrategy.ADVANCED_FULL, advanced());
        this.hybridGraph = hybrid(false, true);
        this.queryRouting = queryRouter == null ? null : queryRouting(queryRouter);
    }

    /** The augmentor of each test-mode strategy. */
    public Map<RagStrategy, RetrievalAugmentor> byStrategy() {
        return Collections.unmodifiableMap(byStrategy);
    }

    public RetrievalAugmentor get(RagStrategy strategy) {
        return byStrategy.get(strategy);
    }

    /** HYBRID_GRAPH without re-rank: the default visitor path (v1.88.2). */
    public RetrievalAugmentor hybridGraph() {
        return hybridGraph;
    }

    /** QUERY_ROUTING, or {@code null} when no query router is configured. */
    public RetrievalAugmentor queryRouting() {
        return queryRouting;
    }

    // ── strategies ──────────────────────────────────────────────────────────

    private RetrievalAugmentor simple() {
        if (queryEmbedder == null) {
            return request -> {
                log.debug("Skipping RAG retrieval - no embedding model configured");
                RagRun run = RagRun.current();
                if (run != null) {
                    run.trace().addWarning("noEmbeddingClient");
                    run.context(RagContextRenderer.EMPTY);
                }
                return new AugmentationResult(request.chatMessage(), List.of());
            };
        }
        ContentRetriever lane = TracingContentRetriever.simple(vectorRetriever(ceStore, queryEmbedder,
                () -> ai.getEmbedding().getTopK()), this::embeddingLabel);
        return DefaultRetrievalAugmentor.builder()
                .contentRetriever(lane)
                .contentAggregator(new ConcatenatingContentAggregator())
                .contentInjector(new SystemPromptContentInjector(renderer, false))
                .executor(DIRECT)
                .build();
    }

    private RetrievalAugmentor hybrid(boolean rerank, boolean graph) {
        // main: hybrid.retrieve(topK * 2) → fetchK = topK * 2 * 3 per lane
        List<ContentRetriever> lanes = lanes(() -> ai.getEmbedding().getTopK() * 6);
        return DefaultRetrievalAugmentor.builder()
                .queryRouter(new DefaultQueryRouter(lanes))
                .contentAggregator(hybridAggregator(HybridContentAggregator.Mode.HYBRID, rerank, graph))
                .contentInjector(new SystemPromptContentInjector(renderer, graph))
                .executor(DIRECT)
                .build();
    }

    private RetrievalAugmentor advanced() {
        // main: hybrid.retrieve(topK) per query → fetchK = topK * 3 per lane
        List<ContentRetriever> lanes = lanes(() -> ai.getEmbedding().getTopK() * 3);
        List<ContentRetriever> hydeLane = documentEmbedder == null ? List.of()
                : List.of(TracingContentRetriever.hyde(vectorRetriever(ceStore, documentEmbedder,
                        () -> ai.getEmbedding().getTopK())));
        QueryRouter queryRouter = query -> RagQueries.isHyde(query) ? hydeLane : lanes;

        HydeQueryTransformer hyde = documentEmbedder == null ? null
                : new HydeQueryTransformer(router.chatModel(null, null), passage -> {
                    RagRun run = RagRun.current();
                    if (run != null) run.trace().setHyde(true, passage);
                });
        AdvancedQueryTransformer transformer = new AdvancedQueryTransformer(ai,
                QueryTransformers.multiQuery(router.chatModel(null, null)), hyde, router::defaultProviderLabel);

        ContentAggregator aggregator = new CompressingContentAggregator(
                hybridAggregator(HybridContentAggregator.Mode.ADVANCED, true, true),
                router,
                contents -> renderer.render(contents, true),
                new CompressionHooks(),
                map -> RagQueries.original(map.keySet()));
        return DefaultRetrievalAugmentor.builder()
                .queryTransformer(transformer)
                .queryRouter(queryRouter)
                .contentAggregator(aggregator)
                .contentInjector(new SystemPromptContentInjector(renderer, true))
                .executor(DIRECT)
                .build();
    }

    private RetrievalAugmentor queryRouting(ProfileQueryRouter profileRouter) {
        QueryRouter logging = query -> {
            Collection<ContentRetriever> routed = profileRouter.router().route(query);
            List<String> types = new ArrayList<>();
            for (ContentRetriever r : routed) {
                ContentType t = profileRouter.typeByRetriever().get(r);
                if (t != null) types.add(t.name());
            }
            log.info("Query routing routedTo=[{}]", String.join(",", types));
            return routed;
        };
        // The routed retrievers return "--- TYPE ---\n<text>" segments; the context is each
        // segment followed by a blank line (the pre-053 QUERY_ROUTING rendering).
        ContentInjector routedInjector = (contents, chatMessage) -> {
            RagRun run = RagRun.current();
            String context;
            if (contents.isEmpty()) {
                if (run != null) run.trace().addWarning("emptyRetrieval");
                context = RagContextRenderer.EMPTY;
            } else {
                StringBuilder sb = new StringBuilder();
                for (Content c : contents) {
                    sb.append(c.textSegment().text()).append("\n\n");
                }
                context = sb.toString();
            }
            if (run != null) run.context(context);
            return chatMessage;
        };
        return DefaultRetrievalAugmentor.builder()
                .queryRouter(logging)
                .contentAggregator(new ConcatenatingContentAggregator())
                .contentInjector(routedInjector)
                .executor(DIRECT)
                .build();
    }

    // ── building blocks ─────────────────────────────────────────────────────

    /** Main's lane order: lexical chunks, lexical content rows, vector chunks, vector content rows. */
    private List<ContentRetriever> lanes(Supplier<Integer> fetchK) {
        List<ContentRetriever> lanes = new ArrayList<>();
        lanes.add(TracingContentRetriever.lexical(
                new Bm25ContentRetriever(Bm25ContentRetriever.Lane.CHUNK, chunkRepository, q -> fetchK.get()), "bm25-chunk"));
        lanes.add(TracingContentRetriever.lexical(
                new Bm25ContentRetriever(Bm25ContentRetriever.Lane.CONTENT, chunkRepository, q -> fetchK.get()), "bm25-ce"));
        if (queryEmbedder != null) {
            lanes.add(TracingContentRetriever.vector(vectorRetriever(chunkStore, queryEmbedder, fetchK), "vector-chunk"));
            lanes.add(TracingContentRetriever.vector(vectorRetriever(ceStore, queryEmbedder, fetchK), "vector-ce"));
        }
        return lanes;
    }

    private ContentRetriever vectorRetriever(EmbeddingStore<TextSegment> store, EmbeddingModel embedder,
                                             Supplier<Integer> maxResults) {
        return EmbeddingStoreContentRetriever.builder()
                .embeddingStore(store)
                .embeddingModel(embedder)
                .dynamicMaxResults(q -> maxResults.get())
                .dynamicMinScore(q -> ai.getEmbedding().getSimilarityThreshold())
                .dynamicFilter(TenantFilters.candidateChat())
                .build();
    }

    private HybridContentAggregator hybridAggregator(HybridContentAggregator.Mode mode, boolean rerank, boolean graph) {
        LlmScoringModel scoring = new LlmScoringModel(router, () -> {
            RagRun run = RagRun.current();
            return run != null ? run.rerankProvider() : null;
        });
        return new HybridContentAggregator(mode, rerank, graph, () -> ai.getEmbedding().getTopK(), chunkStore,
                scoring, router::providerLabel, this::embeddingLabel, 2);
    }

    /** Spec 046 — the query-embedding provider label (e.g. "ollama"). */
    String embeddingLabel() {
        String p = ai.getEmbedding().getProvider();
        return (p == null || p.isBlank()) ? "openai" : p;
    }

    /** Compression gating + trace, as in main's {@code retrieveAdvanced} steps 9-10. */
    private final class CompressionHooks implements CompressingContentAggregator.Hooks {

        @Override
        public boolean active() {
            RagRun run = RagRun.current();
            boolean skip = run != null && run.options().skipCompression();
            boolean force = run != null && run.forceFull();
            if (skip && run != null) {
                run.trace().addWarning("compressionSkipped");
            }
            return !skip && (force || ai.getRag().isCompressionEnabled());
        }

        @Override
        public void onOutcome(CompressingContentAggregator.Outcome outcome, long elapsedMs) {
            RagRun run = RagRun.current();
            if (run == null) return;
            String compressed = outcome.compressed() == null ? "" : outcome.compressed();
            run.trace().setCompression(outcome.raw().length(), compressed.length(), outcome.raw(), compressed);
            run.trace().addStageLatency("compression", elapsedMs, router.defaultProviderLabel());
            if (outcome.rawKept()) {
                run.trace().addWarning("compressionEmptied:rawContextUsed");
                log.warn("Compression emptied the context (raw {} chars kept)", outcome.raw().length());
            }
        }
    }
}
