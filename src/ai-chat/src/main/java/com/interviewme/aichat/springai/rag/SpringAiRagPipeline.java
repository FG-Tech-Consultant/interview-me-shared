package com.interviewme.aichat.springai.rag;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.service.GraphRagService;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagTrace;
import com.interviewme.aichat.springai.embedding.NomicPrefix;
import com.interviewme.aichat.springai.query.HydeQueryTransformer;
import com.interviewme.aichat.springai.query.QueryExpanders;
import com.interviewme.aichat.springai.query.routing.ContentTypeRoutingDocumentRetriever;
import com.interviewme.aichat.springai.rerank.CompressionPostProcessor;
import com.interviewme.aichat.springai.rerank.LlmRerankPostProcessor;
import com.interviewme.aichat.springai.retrieval.ContentEmbeddingVectorStore;
import com.interviewme.aichat.springai.retrieval.DocumentChunkVectorStore;
import com.interviewme.aichat.springai.retrieval.HybridDocumentRetriever;
import com.interviewme.aichat.springai.retrieval.ParentExpansionPostProcessor;
import com.interviewme.aichat.springai.retrieval.QueryEmbedder;
import com.interviewme.aichat.springai.retrieval.RagDocuments;
import com.interviewme.aichat.springai.retrieval.RagQueryContext;
import com.interviewme.aichat.springai.retrieval.RrfDocumentJoiner;
import com.interviewme.aichat.springai.retrieval.TenantFilterExpressions;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.rag.retrieval.search.VectorStoreDocumentRetriever;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-026 (C12) — the RAG pipeline behind {@code RagService} on {@code impl/spring-ai}.
 *
 * <p>Same strategies, same fallback chain, same {@link RagTrace} stages / funnel / warnings and
 * the same context string as main's hand-rolled {@code RagService}; the steps are Spring AI
 * RAG components:
 * <pre>
 *   QueryExpander (QueryExpanders, main's prompt) multiQuery     (ADVANCED_FULL, config-gated)
 *   QueryTransformer (HydeQueryTransformer)       hyde           (config-gated / test-mode)
 *   DocumentRetriever (HybridDocumentRetriever:   lexical / embedding / vector
 *     2x BM25 + 2x VectorStoreDocumentRetriever)
 *   DocumentJoiner (RrfDocumentJoiner, k=60)
 *   DocumentPostProcessor (parent expansion + dedup, LlmRerank, graph, compression)
 *   QueryAugmenter (SystemPromptQueryAugmenter → rag_context, user text unchanged)
 * </pre>
 *
 * <p><b>How the context is obtained without a chat call:</b> this class COMPOSES the advisor's
 * components itself (it does not run {@code RetrievalAugmentationAdvisor.before(..)} on a
 * synthetic request). The stock advisor joins per-query results through a {@code HashMap}
 * keyed by {@code Query}, losing the multi-query order main's dedup keeps, has no slot for the
 * HyDE lane, and does not degrade strategy by strategy. {@link AdvisorRegistry} builds the
 * equivalent advisors from the same instances for the chat-attached form.
 */
@Component
@Slf4j
public class SpringAiRagPipeline {

    public static final String EMPTY = SystemPromptQueryAugmenter.EMPTY_CONTEXT;

    private final AiProperties aiProperties;
    private final LlmRouterService llmRouter;
    private final QueryEmbedder embedder;
    private final ContentEmbeddingVectorStore contentStore;
    private final HybridDocumentRetriever hybrid;
    private final RrfDocumentJoiner joiner;
    private final ParentExpansionPostProcessor parentExpansion;
    private final LlmRerankPostProcessor rerank;
    private final QueryExpanders expanders;
    private final HydeQueryTransformer hyde;
    private final GraphContextPostProcessor graph;
    private final CompressionPostProcessor compression;
    private final ContentTypeRoutingDocumentRetriever routing;
    private final SystemPromptQueryAugmenter augmenter;

    public SpringAiRagPipeline(AiProperties aiProperties,
                               LlmRouterService llmRouter,
                               QueryEmbedder embedder,
                               ContentEmbeddingVectorStore contentStore,
                               DocumentChunkVectorStore chunkStore,
                               HybridDocumentRetriever hybrid,
                               LlmRerankPostProcessor rerank,
                               QueryExpanders expanders,
                               HydeQueryTransformer hyde,
                               GraphContextPostProcessor graph,
                               CompressionPostProcessor compression,
                               ContentTypeRoutingDocumentRetriever routing,
                               SystemPromptQueryAugmenter augmenter) {
        this.aiProperties = aiProperties;
        this.llmRouter = llmRouter;
        this.embedder = embedder;
        this.contentStore = contentStore;
        this.hybrid = hybrid;
        this.joiner = new RrfDocumentJoiner(aiProperties.getEmbedding().getTopK());
        this.parentExpansion = new ParentExpansionPostProcessor(chunkStore);
        this.rerank = rerank;
        this.expanders = expanders;
        this.hyde = hyde;
        this.graph = graph;
        this.compression = compression;
        this.routing = routing;
        this.augmenter = augmenter;
    }

    // ── labels (Spec 046/047) ────────────────────────────────────────────────

    private String llmLabel() {
        return llmRouter.defaultProviderLabel();
    }

    private String embeddingLabel() {
        String p = aiProperties.getEmbedding().getProvider();
        return (p == null || p.isBlank()) ? "openai" : p;
    }

    private void flushRetrievalStages(RagTrace trace) {
        trace.flushStage("lexical");
        trace.flushStage("embedding", embeddingLabel());
        trace.flushStage("vector");
    }

    // ── entry points (RagService) ────────────────────────────────────────────

    /** Default chain: ADVANCED_FULL (if an LLM stage is enabled) / HYBRID_GRAPH(_RERANK) → HYBRID(_RERANK) → QUERY_ROUTING / SIMPLE. */
    public String retrieveContext(Long tenantId, String question, RagTrace trace, RagOptions opts) {
        try {
            return defaultChain(tenantId, question, trace, opts);
        } finally {
            embedder.clear();
        }
    }

    private String defaultChain(Long tenantId, String question, RagTrace trace, RagOptions opts) {
        trace.setStrategy("DEFAULT");
        AiProperties.RagConfig rag = aiProperties.getRag();
        boolean advanced = rag.isMultiQueryEnabled() || rag.isCompressionEnabled()
                || rag.isHydeEnabled() || opts.hydeOverride();
        try {
            if (advanced) {
                trace.setResolvedPath("ADVANCED_FULL");
                return retrieveAdvanced(tenantId, question, trace, opts, false);
            }
            boolean rerankOn = rag.isRerankEnabled() || opts.rerankOnDefault();
            trace.setResolvedPath(rerankOn ? "HYBRID_GRAPH_RERANK" : "HYBRID_GRAPH");
            return retrieveHybridGraph(tenantId, question, trace, opts, rerankOn);
        } catch (Exception e) {
            log.warn("{} RAG failed, falling back to hybrid: {}", advanced ? "Advanced" : "Hybrid+graph", e.getMessage());
            trace.markFallback((advanced ? "advanced" : "hybridGraph") + " failed: " + e.getMessage());
        }

        try {
            boolean rerankOn = aiProperties.getRag().isRerankEnabled() || opts.rerankOnDefault();
            trace.setResolvedPath(rerankOn ? "HYBRID_RERANK" : "HYBRID");
            return retrieveHybrid(tenantId, question, rerankOn, trace, opts);
        } catch (Exception e) {
            log.warn("Hybrid retrieval failed, falling back to legacy: {}", e.getMessage());
            trace.markFallback("hybrid failed: " + e.getMessage());
        }

        if (routing.enabled()) {
            trace.setResolvedPath("QUERY_ROUTING");
            return retrieveWithQueryRouting(tenantId, question, trace);
        }
        trace.setResolvedPath("SIMPLE");
        return retrieveSimple(tenantId, question, trace);
    }

    /** Explicit strategy; a failing strategy degrades to SIMPLE. */
    public String retrieveWithStrategy(Long tenantId, String question, RagStrategy strategy, RagTrace trace,
                                       RagOptions opts) {
        if (strategy == null) {
            return retrieveContext(tenantId, question, trace, opts);
        }
        try {
            return explicitStrategy(tenantId, question, strategy, trace, opts);
        } finally {
            embedder.clear();
        }
    }

    private String explicitStrategy(Long tenantId, String question, RagStrategy strategy, RagTrace trace,
                                    RagOptions opts) {
        trace.setStrategy(strategy.name());
        trace.setResolvedPath(strategy.name());
        try {
            return switch (strategy) {
                case SIMPLE -> retrieveSimple(tenantId, question, trace);
                case HYBRID -> retrieveHybrid(tenantId, question, false, trace, opts);
                case HYBRID_RERANK -> retrieveHybrid(tenantId, question, true, trace, opts);
                case HYBRID_GRAPH_RERANK -> retrieveHybridGraph(tenantId, question, trace, opts, true);
                case ADVANCED_FULL -> retrieveAdvanced(tenantId, question, trace, opts, true);
            };
        } catch (Exception e) {
            log.warn("Strategy {} retrieval failed tenantId={}, falling back to simple vector: {}",
                    strategy, tenantId, e.getMessage());
            trace.markFallback("strategy " + strategy + " failed: " + e.getMessage());
            trace.setResolvedPath("SIMPLE");
            return retrieveSimple(tenantId, question, trace);
        }
    }

    // ── strategies ───────────────────────────────────────────────────────────

    private Query query(Long tenantId, String question, int fusedK, RagTrace trace) {
        return new Query(question, List.of(), RagQueryContext.of(tenantId, fusedK, trace));
    }

    /** Hybrid lanes → RRF → parent expansion + source dedup, for ONE query. */
    private List<Document> hybridCandidates(Query query) {
        Map<Query, List<List<Document>>> perQuery = new LinkedHashMap<>();
        perQuery.put(query, List.of(hybrid.retrieve(query)));
        return parentExpansion.process(query, joiner.join(perQuery));
    }

    private String render(Query query, List<Document> docs, String graphContext) {
        if (!graphContext.isEmpty()) {
            query.context().put(RagQueryContext.GRAPH_CONTEXT, graphContext);
        }
        augmenter.augment(query, docs);
        return (String) query.context().get(RagQueryContext.RAG_CONTEXT);
    }

    private List<Document> rerankStage(Long tenantId, String question, List<Document> candidates, int topK,
                                       RagTrace trace, RagOptions opts) {
        long rr = System.nanoTime();
        String provider = rerank.provider(opts.rerankOnDefault());
        List<Document> reranked = rerank.rerank(tenantId, question, candidates, topK, provider);
        trace.addStageLatency("rerank", msSince(rr), llmRouter.providerLabel(provider));
        trace.setPostRerank(RagDocuments.toRetrieved(reranked));
        trace.addFunnel("reranked", reranked.size());
        return reranked;
    }

    private String retrieveHybrid(Long tenantId, String question, boolean rerankOn, RagTrace trace, RagOptions opts) {
        int topK = aiProperties.getEmbedding().getTopK();
        Query query = query(tenantId, question, topK * 2, trace);
        List<Document> candidates = hybridCandidates(query);
        flushRetrievalStages(trace);

        if (candidates.isEmpty()) {
            trace.addWarning("emptyRetrieval");
            return EMPTY;
        }
        trace.setPreRerank(RagDocuments.toRetrieved(candidates));
        trace.addFunnel("fusedCandidates", candidates.size());

        List<Document> selected = rerankOn
                ? rerankStage(tenantId, question, candidates, topK, trace, opts)
                : limit(candidates, topK);
        log.info("Hybrid RAG tenantId={} question='{}' candidates={} selected={} rerank={}",
                tenantId, truncate(question), candidates.size(), selected.size(), rerankOn);
        return render(query, selected, "");
    }

    private String retrieveHybridGraph(Long tenantId, String question, RagTrace trace, RagOptions opts,
                                       boolean rerankOn) {
        int topK = aiProperties.getEmbedding().getTopK();
        Query query = query(tenantId, question, topK * 2, trace);
        List<Document> candidates = hybridCandidates(query);
        flushRetrievalStages(trace);

        if (candidates.isEmpty()) {
            trace.addWarning("emptyRetrieval");
            return EMPTY;
        }
        trace.setPreRerank(RagDocuments.toRetrieved(candidates));
        trace.addFunnel("fusedCandidates", candidates.size());

        List<Document> selected;
        if (rerankOn) {
            selected = rerankStage(tenantId, question, candidates, topK, trace, opts);
        } else {
            selected = limit(candidates, topK);
            trace.addFunnel("topK", selected.size());
        }

        long gr = System.nanoTime();
        GraphRagService.GraphContext graphCtx = graph.enrich(question, selected, trace);
        String graphContext = graph.render(graphCtx);
        trace.addStageLatency("graph", msSince(gr));

        log.info("Hybrid+Graph RAG tenantId={} candidates={} selected={} rerank={} graphSkills={}",
                tenantId, candidates.size(), selected.size(), rerankOn, graphCtx.mentionedSkills().size());
        return render(query, selected, graphContext);
    }

    /** {@code forceFull}: explicit ADVANCED_FULL runs multi-query and compression even when their flags are off. */
    private String retrieveAdvanced(Long tenantId, String question, RagTrace trace, RagOptions opts, boolean forceFull) {
        int topK = aiProperties.getEmbedding().getTopK();
        AiProperties.RagConfig rag = aiProperties.getRag();
        Query original = query(tenantId, question, topK, trace);

        // 1. Multi-query expansion (main's request through a QueryExpander).
        long t0 = System.nanoTime();
        List<Query> queries;
        if (forceFull || rag.isMultiQueryEnabled()) {
            queries = expanders.multiQuery(tenantId).expand(original);
            trace.setMultiQueryVariants(queries.stream().map(Query::text).toList());
            trace.addStageLatency("multiQuery", msSince(t0), llmLabel());
        } else {
            queries = List.of(original);
        }

        // 2. HyDE: passage → embedded as a document → extra content-row lane.
        Query hydeQuery = null;
        float[] hydeVector = null;
        if (rag.isHydeEnabled() || opts.hydeOverride()) {
            t0 = System.nanoTime();
            Query transformed = hyde.transform(original);
            if (RagQueryContext.hyde(transformed)) {
                String asDocument = NomicPrefix.document(transformed.text());
                try {
                    hydeVector = embedder.embed(asDocument);
                    hydeQuery = transformed.mutate().text(asDocument).build();
                } catch (Exception e) {
                    log.warn("HyDE generation failed, will use standard query embedding: {}", e.getMessage());
                }
            }
            trace.addStageLatency("hyde", msSince(t0), llmLabel());
        }

        // 3. Hybrid retrieval per variant (lanes traced for the primary query only), 4. HyDE lane, joined in order.
        t0 = System.nanoTime();
        Map<Query, List<List<Document>>> perQuery = new LinkedHashMap<>();
        for (int i = 0; i < queries.size(); i++) {
            // Every variant is retrieved, even one whose text repeats an earlier one (main's
            // loop over the list); the variant index keeps the map keys distinct.
            Query q = i == 0 ? queries.get(i) : RagQueryContext.variant(queries.get(i), i);
            perQuery.put(q, List.of(hybrid.retrieve(q)));
        }
        if (hydeQuery != null) {
            // Main searched with the vector embedded above: no second embedding call.
            embedder.reuse(hydeQuery.text(), hydeVector);
            Query hq = RagQueryContext.untraced(hydeQuery);
            perQuery.put(hq, List.of(VectorStoreDocumentRetriever.builder()
                    .vectorStore(contentStore)
                    .topK(topK)
                    .similarityThreshold(aiProperties.getEmbedding().getSimilarityThreshold())
                    .filterExpression(TenantFilterExpressions.candidateChat(tenantId))
                    .build()
                    .retrieve(hq)));
        }
        List<Document> candidates = parentExpansion.process(original, joiner.join(perQuery));
        trace.recordStageLatency("retrieval", msSince(t0));
        flushRetrievalStages(trace);

        if (candidates.isEmpty()) {
            trace.addWarning("emptyRetrieval");
            return EMPTY;
        }

        // 5. Re-rank.
        trace.setPreRerank(RagDocuments.toRetrieved(candidates));
        trace.addFunnel("fusedCandidates", candidates.size());
        List<Document> reranked = rerankStage(tenantId, question, candidates, topK, trace, opts);

        // 6. Graph RAG.
        t0 = System.nanoTime();
        GraphRagService.GraphContext graphCtx = graph.enrich(question, reranked, trace);
        String graphContext = graph.render(graphCtx);
        trace.addStageLatency("graph", msSince(t0));

        // 7-8. Raw context (blocks + graph block).
        String raw = render(original, reranked, graphContext);

        // 9. Contextual compression (config-gated; test mode can skip it).
        if (opts.skipCompression() || !(forceFull || rag.isCompressionEnabled())) {
            if (opts.skipCompression()) {
                trace.addWarning("compressionSkipped");
            }
            log.info("Advanced RAG tenantId={} queries={} reranked={} (compression SKIPPED)",
                    tenantId, queries.size(), reranked.size());
            return raw;
        }
        t0 = System.nanoTime();
        String compressed = compression.compress(tenantId, question, raw);
        trace.setCompression(raw.length(), compressed.length(), raw, compressed);
        trace.addStageLatency("compression", msSince(t0), llmLabel());

        if (CompressionPostProcessor.emptied(compressed)) {
            trace.addWarning("compressionEmptied:rawContextUsed");
            log.warn("Compression emptied the context tenantId={} (raw {} chars kept)", tenantId, raw.length());
            return raw;
        }
        log.info("Advanced RAG tenantId={} queries={} totalCandidates={} reranked={} graphSkills={} compressed={}→{}chars",
                tenantId, queries.size(), candidates.size(), reranked.size(), graphCtx.mentionedSkills().size(),
                raw.length(), compressed.length());
        return compressed;
    }

    private String retrieveWithQueryRouting(Long tenantId, String question, RagTrace trace) {
        Query query = query(tenantId, question, aiProperties.getEmbedding().getTopK(), trace);
        // Main's router never threw (DO_NOT_ROUTE: a failed or unparsable routing call routes
        // nowhere); a failure of the per-type retrieval propagates, as it did on main.
        List<Document> docs = routing.retrieve(query);
        if (docs.isEmpty()) {
            trace.addWarning("emptyRetrieval");
            return EMPTY;
        }
        return render(query, docs, "");
    }

    /** SIMPLE: vector-only top-K over content rows ({@code VectorStoreDocumentRetriever}). */
    private String retrieveSimple(Long tenantId, String question, RagTrace trace) {
        if (!embedder.available()) {
            log.debug("Skipping RAG retrieval - no EmbeddingModel configured");
            trace.addWarning("noEmbeddingClient");
            return EMPTY;
        }
        long emb = System.nanoTime();
        boolean embedded = false;
        try {
            embedder.embed(NomicPrefix.query(question));
            embedded = true;
        } catch (Exception e) {
            log.warn("Embedding generation failed for RAG: {}", e.getMessage());
            trace.addWarning("embeddingFailed");
        }
        trace.addStageLatency("embedding", msSince(emb), embeddingLabel());

        long vec = System.nanoTime();
        List<Document> results = List.of();
        if (embedded) {
            try {
                results = simpleSearch(tenantId, question);
            } catch (Exception e) {
                log.warn("Vector search failed for RAG: {}", e.getMessage());
                trace.addWarning("vectorFailed");
            }
        }
        trace.addStageLatency("vector", msSince(vec));

        trace.setVectorResults(RagDocuments.toLaneHits(results));
        trace.setPreRerank(RagDocuments.toLaneHits(results));
        trace.addFunnel("vectorHits", results.size());
        log.info("RAG retrieval tenantId={} question='{}' resultsFound={} types=[{}]", tenantId, truncate(question),
                results.size(), results.isEmpty() ? "none"
                        : String.join(",", results.stream().map(RagDocuments::type).toList()));

        if (results.isEmpty()) {
            trace.addWarning("emptyRetrieval");
            return EMPTY;
        }
        Map<String, Object> ctx = new HashMap<>();
        Query renderQuery = StringUtils.hasText(question) ? new Query(question, List.of(), ctx) : new Query("-", List.of(), ctx);
        return render(renderQuery, results, "");
    }

    private List<Document> simpleSearch(Long tenantId, String question) {
        int topK = aiProperties.getEmbedding().getTopK();
        double threshold = aiProperties.getEmbedding().getSimilarityThreshold();
        if (!StringUtils.hasText(question)) {
            // Query requires text; a blank question goes to the store directly.
            return contentStore.similaritySearch(SearchRequest.builder().query(question).topK(topK)
                    .similarityThreshold(threshold).filterExpression(TenantFilterExpressions.candidateChat(tenantId))
                    .build());
        }
        Map<String, Object> ctx = new HashMap<>();
        ctx.put(VectorStoreDocumentRetriever.FILTER_EXPRESSION, TenantFilterExpressions.candidateChat(tenantId));
        return VectorStoreDocumentRetriever.builder()
                .vectorStore(contentStore)
                .topK(topK)
                .similarityThreshold(threshold)
                .build()
                .retrieve(new Query(question, List.of(), ctx));
    }

    private static List<Document> limit(List<Document> docs, int n) {
        return docs.size() > n ? new ArrayList<>(docs.subList(0, n)) : docs;
    }

    private static long msSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    private static String truncate(String s) {
        return s.length() > 50 ? s.substring(0, 50) + "..." : s;
    }
}
