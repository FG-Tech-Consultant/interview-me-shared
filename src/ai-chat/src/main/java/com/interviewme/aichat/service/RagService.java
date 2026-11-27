package com.interviewme.aichat.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.client.EmbeddingClient;
import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.model.ContentEmbedding;
import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.repository.ContentEmbeddingRepository;
import com.interviewme.aichat.service.HybridRetrievalService.RetrievedDocument;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.rag.content.Content;
import dev.langchain4j.rag.content.retriever.ContentRetriever;
import dev.langchain4j.rag.query.Metadata;
import dev.langchain4j.rag.query.Query;
import dev.langchain4j.rag.query.router.LanguageModelQueryRouter;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.lang.Nullable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

@Service
@Slf4j
public class RagService {

    private final EmbeddingClient embeddingClient;
    private final ContentEmbeddingRepository embeddingRepository;
    private final AiProperties aiProperties;
    private final LanguageModelQueryRouter queryRouter;
    private final HybridRetrievalService hybridRetrievalService;
    private final ReRankingService reRankingService;
    private final MultiQueryExpander multiQueryExpander;
    private final HyDEService hydeService;
    private final GraphRagService graphRagService;
    private final ContextualCompressionService compressionService;
    private final RagasEvaluationService ragasService;
    private final LlmRouterService llmRouter;

    public RagService(@Nullable EmbeddingClient embeddingClient,
                      ContentEmbeddingRepository embeddingRepository,
                      AiProperties aiProperties,
                      @Autowired(required = false) @Nullable LanguageModelQueryRouter queryRouter,
                      HybridRetrievalService hybridRetrievalService,
                      ReRankingService reRankingService,
                      MultiQueryExpander multiQueryExpander,
                      HyDEService hydeService,
                      GraphRagService graphRagService,
                      ContextualCompressionService compressionService,
                      RagasEvaluationService ragasService,
                      LlmRouterService llmRouter) {
        this.embeddingClient = embeddingClient;
        this.embeddingRepository = embeddingRepository;
        this.aiProperties = aiProperties;
        this.queryRouter = queryRouter;
        this.hybridRetrievalService = hybridRetrievalService;
        this.reRankingService = reRankingService;
        this.multiQueryExpander = multiQueryExpander;
        this.hydeService = hydeService;
        this.graphRagService = graphRagService;
        this.compressionService = compressionService;
        this.ragasService = ragasService;
        this.llmRouter = llmRouter;
    }

    /** Spec 046 — "provider/model" for LLM stages (e.g. "openai/claude-sonnet-4"). */
    private String llmLabel() {
        return llmRouter.defaultProviderLabel();
    }

    /** Spec 046 — the query-embedding provider (e.g. "ollama"), for the embedding stage. */
    private String embeddingLabel() {
        String p = aiProperties.getEmbedding().getProvider();
        return (p == null || p.isBlank()) ? "openai" : p;
    }

    /** Spec 047 — provider for the re-ranker: fast local model by default,
     *  the answer model when the operator toggles "rerank on default", falling
     *  back to default if the configured rerank provider has no client. */
    private String rerankProvider(RagOptions opts) {
        if (opts.rerankOnDefault()) return aiProperties.getDefaultProvider();
        String p = aiProperties.getRag().getRerankProvider();
        return (p != null && !p.isBlank() && llmRouter.hasProvider(p)) ? p : aiProperties.getDefaultProvider();
    }

    /** Spec 046 — stream the lexical / embedding / vector lanes accumulated by HybridRetrievalService. */
    private void flushRetrievalStages(RagTrace trace) {
        trace.flushStage("lexical");
        trace.flushStage("embedding", embeddingLabel());
        trace.flushStage("vector");
    }

    @Transactional(readOnly = true)
    public String retrieveContext(Long tenantId, String question) {
        return retrieveContext(tenantId, question, new RagTrace());
    }

    /**
     * Spec 043 — trace-aware default pipeline. Same advanced→hybrid→routing→simple
     * fallback chain as before; the {@link RagTrace} records the resolved path and
     * every stage's artifacts for the audit + test-mode console.
     */
    @Transactional(readOnly = true)
    public String retrieveContext(Long tenantId, String question, RagTrace trace) {
        return retrieveContext(tenantId, question, trace, RagOptions.defaults());
    }

    /** Spec 046/047 — {@code opts} carries test-mode pipeline overrides. */
    @Transactional(readOnly = true)
    public String retrieveContext(Long tenantId, String question, RagTrace trace, RagOptions opts) {
        trace.setStrategy("DEFAULT");
        // v1.86.0 — the extra-LLM stages (multi-query, HyDE, compression) are
        // config-gated and OFF by default, so the default visitor path is
        // hybrid + graph + rerank with a single LLM generation (the answer).
        // Enabling any of them via AI_RAG_* env vars re-routes through the
        // advanced pipeline, which itself honors the same flags per stage.
        AiProperties.RagConfig rag = aiProperties.getRag();
        boolean advanced = rag.isMultiQueryEnabled() || rag.isCompressionEnabled()
                || rag.isHydeEnabled() || opts.hydeOverride();
        try {
            if (advanced) {
                trace.setResolvedPath("ADVANCED_FULL");
                return retrieveAdvanced(tenantId, question, trace, opts, false);
            }
            // v1.88.2 — default path reranks only when explicitly enabled
            // (AI_RAG_RERANK_ENABLED) or forced by the test-mode toggle.
            boolean rerank = rag.isRerankEnabled() || opts.rerankOnDefault();
            trace.setResolvedPath(rerank ? "HYBRID_GRAPH_RERANK" : "HYBRID_GRAPH");
            return retrieveHybridGraphRerank(tenantId, question, trace, opts, rerank);
        } catch (Exception e) {
            log.warn("{} RAG failed, falling back to hybrid: {}",
                advanced ? "Advanced" : "Hybrid+graph", e.getMessage());
            trace.markFallback((advanced ? "advanced" : "hybridGraph") + " failed: " + e.getMessage());
        }

        // Fallback 1: hybrid retrieval
        try {
            boolean rerank = aiProperties.getRag().isRerankEnabled() || opts.rerankOnDefault();
            trace.setResolvedPath(rerank ? "HYBRID_RERANK" : "HYBRID");
            return retrieveHybrid(tenantId, question, rerank, trace, opts);
        } catch (Exception e) {
            log.warn("Hybrid retrieval failed, falling back to legacy: {}", e.getMessage());
            trace.markFallback("hybrid failed: " + e.getMessage());
        }

        // Fallback 2: query routing or simple vector
        if (queryRouter != null) {
            trace.setResolvedPath("QUERY_ROUTING");
            return retrieveWithQueryRouting(tenantId, question, trace);
        }
        trace.setResolvedPath("SIMPLE");
        return retrieveWithFallback(tenantId, question, trace);
    }

    /**
     * Spec 042 — explicit strategy dispatch for the test-mode strategy selector.
     * Spec 043 — trace-aware; each strategy maps to one generation of this
     * pipeline. A failing strategy degrades to simple vector retrieval.
     */
    @Transactional(readOnly = true)
    public String retrieveWithStrategy(Long tenantId, String question, RagStrategy strategy) {
        return retrieveWithStrategy(tenantId, question, strategy, new RagTrace());
    }

    @Transactional(readOnly = true)
    public String retrieveWithStrategy(Long tenantId, String question, RagStrategy strategy, RagTrace trace) {
        return retrieveWithStrategy(tenantId, question, strategy, trace, RagOptions.defaults());
    }

    /** Spec 046/047 — {@code opts} carries test-mode pipeline overrides. */
    @Transactional(readOnly = true)
    public String retrieveWithStrategy(Long tenantId, String question, RagStrategy strategy, RagTrace trace, RagOptions opts) {
        if (strategy == null) {
            return retrieveContext(tenantId, question, trace, opts);
        }
        trace.setStrategy(strategy.name());
        trace.setResolvedPath(strategy.name());
        try {
            return switch (strategy) {
                case SIMPLE -> retrieveWithFallback(tenantId, question, trace);
                case HYBRID -> retrieveHybrid(tenantId, question, false, trace, opts);
                case HYBRID_RERANK -> retrieveHybrid(tenantId, question, true, trace, opts);
                case HYBRID_GRAPH_RERANK -> retrieveHybridGraphRerank(tenantId, question, trace, opts, true);
                // Explicit test-mode selection forces the full pipeline (multi-query +
                // compression) regardless of the config flags, so it stays comparable.
                case ADVANCED_FULL -> retrieveAdvanced(tenantId, question, trace, opts, true);
            };
        } catch (Exception e) {
            log.warn("Strategy {} retrieval failed tenantId={}, falling back to simple vector: {}",
                strategy, tenantId, e.getMessage());
            trace.markFallback("strategy " + strategy + " failed: " + e.getMessage());
            trace.setResolvedPath("SIMPLE");
            return retrieveWithFallback(tenantId, question, trace);
        }
    }

    /** {@code forceFull} — explicit ADVANCED_FULL strategy: run the LLM stages
     *  (multi-query, compression) even when their config flags are off. */
    private String retrieveAdvanced(Long tenantId, String question, RagTrace trace, RagOptions opts, boolean forceFull) {
        int topK = aiProperties.getEmbedding().getTopK();

        // 1. Multi-query expansion: generate alternative perspectives. v1.86.0 —
        //    an extra LLM call, so config-gated (ai.rag.multi-query-enabled=false).
        long t0 = System.nanoTime();
        List<String> queries;
        if (forceFull || aiProperties.getRag().isMultiQueryEnabled()) {
            queries = multiQueryExpander.expand(tenantId, question);
            trace.setMultiQueryVariants(queries);
            // Spec 046 — multi-query expansion is an LLM call; surface provider/model.
            trace.addStageLatency("multiQuery", msSince(t0), llmLabel());
        } else {
            queries = List.of(question);
        }

        // 2. HyDE: generate hypothetical document embedding. Spec 046 — HyDE is a
        //    full extra LLM generation (6–18s) with marginal benefit, so it is OFF
        //    by default (ai.rag.hyde-enabled=false); a test-mode enableHyde request
        //    forces it on. When skipped, the pipeline still runs on the multi-query
        //    hybrid candidates (hydeEmbedding == null is fully handled below).
        String hydeEmbedding = null;
        if (aiProperties.getRag().isHydeEnabled() || opts.hydeOverride()) {
            t0 = System.nanoTime();
            hydeEmbedding = hydeService.generateHypotheticalEmbedding(tenantId, question, trace);
            trace.addStageLatency("hyde", msSince(t0), llmLabel());
        }

        // 3. Retrieve for each query variant via hybrid retrieval (lanes recorded for the primary query)
        t0 = System.nanoTime();
        Map<String, RetrievedDocument> allDocs = new LinkedHashMap<>();
        boolean first = true;
        for (String query : queries) {
            List<RetrievedDocument> results = hybridRetrievalService.retrieve(tenantId, query, topK, first ? trace : null);
            first = false;
            for (RetrievedDocument doc : results) {
                // Spec 043 — dedup by SOURCE (type:id), not text. The old key included
                // text.hashCode(), so every chunk slice AND the full embedding of the
                // same document survived → the same PROFILE_SUMMARY/JOB was repeated
                // 3-4× in the context (parent expansion returns the same full text).
                String key = doc.getContentType() + ":" + doc.getContentId();
                allDocs.putIfAbsent(key, doc);
            }
        }

        // 4. If HyDE embedding is available, also do a vector-only search with it
        if (hydeEmbedding != null) {
            List<ContentEmbedding> hydeResults = embeddingRepository.findTopKBySimilarity(
                tenantId, hydeEmbedding, topK, aiProperties.getEmbedding().getSimilarityThreshold());
            for (ContentEmbedding ce : hydeResults) {
                String key = ce.getContentType() + ":" + ce.getContentId();
                allDocs.putIfAbsent(key, RetrievedDocument.fromContentEmbedding(ce));
            }
        }
        // Spec 044 — keep the "retrieval" umbrella in the trace (043 console) but do
        // NOT stream it; instead stream the split lexical + vector lanes recorded by
        // HybridRetrievalService for the primary query.
        trace.recordStageLatency("retrieval", msSince(t0));
        flushRetrievalStages(trace);

        if (allDocs.isEmpty()) {
            trace.addWarning("emptyRetrieval");
            return "No specific information available.";
        }

        // 5. Re-rank all candidates
        List<RetrievedDocument> candidates = new ArrayList<>(allDocs.values());
        trace.setPreRerank(candidates);
        trace.addFunnel("fusedCandidates", candidates.size());
        t0 = System.nanoTime();
        String rerankProv = rerankProvider(opts);
        List<RetrievedDocument> reranked = reRankingService.reRank(tenantId, question, candidates, topK, rerankProv);
        trace.setPostRerank(reranked);
        trace.addFunnel("reranked", reranked.size());
        // Spec 047 — surface the ACTUAL re-ranker provider/model (fast local model by default).
        trace.addStageLatency("rerank", msSince(t0), llmRouter.providerLabel(rerankProv));

        // 6. Graph RAG: enrich with graph context
        t0 = System.nanoTime();
        List<String> retrievedTexts = reranked.stream()
            .map(RetrievedDocument::getText)
            .collect(Collectors.toList());
        GraphRagService.GraphContext graphCtx = graphRagService.enrichWithGraphContext(question, retrievedTexts);
        trace.setGraph(graphCtx);
        String graphContextStr = graphRagService.buildGraphContextString(graphCtx);
        trace.addStageLatency("graph", msSince(t0));

        // 7. Build raw context
        StringBuilder rawContext = new StringBuilder();
        for (RetrievedDocument doc : reranked) {
            rawContext.append("--- ").append(doc.getContentType()).append(" ---\n")
                      .append(doc.getContextText())
                      .append("\n\n");
        }

        // 8. Append graph context
        if (!graphContextStr.isEmpty()) {
            rawContext.append(graphContextStr).append("\n");
        }

        // 9. Contextual compression. Spec 047 — test mode can skip it entirely
        //    (raw context → answer LLM) so the compression LLM can't refuse/nuke
        //    the context (e.g. on a prompt-injection inside a document).
        //    v1.86.0 — also an extra LLM call, so config-gated like multi-query.
        String rawContextStr = rawContext.toString();
        if (opts.skipCompression() || !(forceFull || aiProperties.getRag().isCompressionEnabled())) {
            if (opts.skipCompression()) {
                trace.addWarning("compressionSkipped");
            }
            log.info("Advanced RAG tenantId={} queries={} reranked={} (compression SKIPPED)",
                tenantId, queries.size(), reranked.size());
            return rawContextStr;
        }
        t0 = System.nanoTime();
        String compressed = compressionService.compress(tenantId, question, rawContextStr);
        trace.setCompression(rawContextStr.length(), compressed.length(), rawContextStr, compressed);
        // Spec 046 — contextual compression is an LLM distillation of the retrieved
        // context toward the question; surface provider/model (this is why it's slow).
        trace.addStageLatency("compression", msSince(t0), llmLabel());

        // v1.87.0 — safety net: the compression LLM can nuke a healthy context
        // (it is instructed to output "No relevant information found." when it
        // judges nothing relevant — PROD msg 246 lost 20 reranked docs to this).
        // An emptied/near-empty output falls back to the raw retrieved context.
        String compressedStripped = compressed == null ? "" : compressed.strip();
        if (compressedStripped.isEmpty()
                || compressedStripped.equalsIgnoreCase("No relevant information found.")) {
            trace.addWarning("compressionEmptied:rawContextUsed");
            log.warn("Compression emptied the context tenantId={} (raw {} chars kept)",
                tenantId, rawContextStr.length());
            return rawContextStr;
        }

        log.info("Advanced RAG tenantId={} queries={} totalCandidates={} reranked={} graphSkills={} compressed={}→{}chars",
            tenantId, queries.size(), allDocs.size(), reranked.size(),
            graphCtx.mentionedSkills().size(),
            rawContext.length(), compressed.length());

        return compressed;
    }

    /**
     * Triggers async RAGAS evaluation after a response is generated.
     * Call this from the chat service after sending the response.
     */
    @Async
    public void evaluateAsync(Long tenantId, String question, String context, String answer) {
        ragasService.evaluate(tenantId, question, context, answer);
    }

    /** Spec 043 — collapse chunk-slices / duplicate embeddings of the same source doc. */
    private static List<RetrievedDocument> dedupBySource(List<RetrievedDocument> docs) {
        Map<String, RetrievedDocument> bySource = new LinkedHashMap<>();
        for (RetrievedDocument d : docs) {
            bySource.putIfAbsent(d.getContentType() + ":" + d.getContentId(), d);
        }
        return new ArrayList<>(bySource.values());
    }

    private String retrieveHybrid(Long tenantId, String question, boolean rerank, RagTrace trace, RagOptions opts) {
        int topK = aiProperties.getEmbedding().getTopK();

        List<RetrievedDocument> candidates = dedupBySource(hybridRetrievalService.retrieve(tenantId, question, topK * 2, trace));
        // Spec 046 — stream the lexical/embedding/vector lanes (were silent for this strategy).
        flushRetrievalStages(trace);

        if (candidates.isEmpty()) {
            trace.addWarning("emptyRetrieval");
            return "No specific information available.";
        }
        trace.setPreRerank(candidates);
        trace.addFunnel("fusedCandidates", candidates.size());

        // Spec 042 — rerank=false keeps pure RRF order so the HYBRID strategy
        // differs from HYBRID_RERANK by exactly one pipeline stage.
        List<RetrievedDocument> selected;
        if (rerank) {
            long rr = System.nanoTime();
            String rerankProv = rerankProvider(opts);
            selected = reRankingService.reRank(tenantId, question, candidates, topK, rerankProv);
            trace.addStageLatency("rerank", msSince(rr), llmRouter.providerLabel(rerankProv));
            trace.setPostRerank(selected);
            trace.addFunnel("reranked", selected.size());
        } else {
            selected = candidates.stream().limit(topK).collect(Collectors.toList());
        }

        StringBuilder context = new StringBuilder();
        for (RetrievedDocument doc : selected) {
            context.append("--- ").append(doc.getContentType()).append(" ---\n")
                   .append(doc.getContextText())
                   .append("\n\n");
        }

        log.info("Hybrid RAG tenantId={} question='{}' candidates={} selected={} rerank={}",
            tenantId,
            question.length() > 50 ? question.substring(0, 50) + "..." : question,
            candidates.size(), selected.size(), rerank);

        return context.toString();
    }

    /**
     * Spec 042 — hybrid + re-rank + Graph RAG enrichment, WITHOUT multi-query,
     * HyDE and compression.
     */
    private String retrieveHybridGraphRerank(Long tenantId, String question, RagTrace trace, RagOptions opts,
                                             boolean rerank) {
        int topK = aiProperties.getEmbedding().getTopK();

        List<RetrievedDocument> candidates = dedupBySource(hybridRetrievalService.retrieve(tenantId, question, topK * 2, trace));
        // Spec 046 — stream the lexical/embedding/vector lanes for this strategy too.
        flushRetrievalStages(trace);

        if (candidates.isEmpty()) {
            trace.addWarning("emptyRetrieval");
            return "No specific information available.";
        }
        trace.setPreRerank(candidates);
        trace.addFunnel("fusedCandidates", candidates.size());

        // v1.88.2 — rerank=false keeps pure RRF order (same contract as
        // retrieveHybrid): no extra LLM call on the default visitor path.
        List<RetrievedDocument> reranked;
        if (rerank) {
            long rr = System.nanoTime();
            String rerankProv = rerankProvider(opts);
            reranked = reRankingService.reRank(tenantId, question, candidates, topK, rerankProv);
            trace.addStageLatency("rerank", msSince(rr), llmRouter.providerLabel(rerankProv));
            trace.setPostRerank(reranked);
            trace.addFunnel("reranked", reranked.size());
        } else {
            reranked = candidates.stream().limit(topK).collect(Collectors.toList());
            trace.addFunnel("topK", reranked.size());
        }

        long gr = System.nanoTime();
        List<String> retrievedTexts = reranked.stream()
            .map(RetrievedDocument::getText)
            .collect(Collectors.toList());
        GraphRagService.GraphContext graphCtx = graphRagService.enrichWithGraphContext(question, retrievedTexts);
        trace.setGraph(graphCtx);
        String graphContextStr = graphRagService.buildGraphContextString(graphCtx);
        trace.addStageLatency("graph", msSince(gr));

        StringBuilder context = new StringBuilder();
        for (RetrievedDocument doc : reranked) {
            context.append("--- ").append(doc.getContentType()).append(" ---\n")
                   .append(doc.getContextText())
                   .append("\n\n");
        }
        if (!graphContextStr.isEmpty()) {
            context.append(graphContextStr).append("\n");
        }

        log.info("Hybrid+Graph RAG tenantId={} candidates={} selected={} rerank={} graphSkills={}",
            tenantId, candidates.size(), reranked.size(), rerank, graphCtx.mentionedSkills().size());

        return context.toString();
    }

    private String retrieveWithQueryRouting(Long tenantId, String question, RagTrace trace) {
        Metadata metadata = Metadata.from(UserMessage.from(question), tenantId, List.of());
        Query query = Query.from(question, metadata);

        Collection<ContentRetriever> routed;
        try {
            routed = queryRouter.route(query);
        } catch (Exception e) {
            log.warn("Query routing failed, falling back to default retrieval: {}", e.getMessage());
            trace.markFallback("query routing failed: " + e.getMessage());
            trace.setResolvedPath("SIMPLE");
            return retrieveWithFallback(tenantId, question, trace);
        }

        List<String> routedTypes = new ArrayList<>();
        for (ContentRetriever retriever : routed) {
            if (retriever instanceof ProfileContentRetriever pcr) {
                routedTypes.add(pcr.getContentType().name());
            }
        }
        log.info("Query routing tenantId={} question='{}' routedTo=[{}]",
                tenantId,
                question.length() > 50 ? question.substring(0, 50) + "..." : question,
                String.join(",", routedTypes));

        List<Content> allContent = new ArrayList<>();
        for (ContentRetriever retriever : routed) {
            allContent.addAll(retriever.retrieve(query));
        }

        if (allContent.isEmpty()) {
            trace.addWarning("emptyRetrieval");
            return "No specific information available.";
        }

        StringBuilder context = new StringBuilder();
        for (Content content : allContent) {
            context.append(content.textSegment().text()).append("\n\n");
        }
        return context.toString();
    }

    private String retrieveWithFallback(Long tenantId, String question, RagTrace trace) {
        if (embeddingClient == null) {
            log.debug("Skipping RAG retrieval - no EmbeddingClient configured");
            trace.addWarning("noEmbeddingClient");
            return "No specific information available.";
        }
        // Spec 046 — SIMPLE strategy: ALWAYS stream the embedding + vector lanes
        // (were silent), even if the embedding provider fails, so the timeline shows
        // the pipeline consistently. Failures degrade to an empty result.
        long emb = System.nanoTime();
        float[] questionEmbedding = null;
        try {
            questionEmbedding = embeddingClient.embed("search_query: " + question);
        } catch (Exception e) {
            log.warn("Embedding generation failed for RAG: {}", e.getMessage());
            trace.addWarning("embeddingFailed");
        }
        trace.addStageLatency("embedding", msSince(emb), embeddingLabel());

        long vec = System.nanoTime();
        List<ContentEmbedding> results = List.of();
        if (questionEmbedding != null) {
            try {
                String embeddingStr = EmbeddingService.floatArrayToString(questionEmbedding);
                results = embeddingRepository.findTopKBySimilarity(
                        tenantId,
                        embeddingStr,
                        aiProperties.getEmbedding().getTopK(),
                        aiProperties.getEmbedding().getSimilarityThreshold());
            } catch (Exception e) {
                log.warn("Vector search failed for RAG: {}", e.getMessage());
                trace.addWarning("vectorFailed");
            }
        }
        trace.addStageLatency("vector", msSince(vec));

        // Spec 043 — record the vector-only lane for the trace.
        List<RetrievedDocument> vectorDocs = results.stream()
                .map(RetrievedDocument::fromContentEmbedding)
                .collect(Collectors.toList());
        trace.setVectorResults(vectorDocs);
        trace.setPreRerank(vectorDocs);
        trace.addFunnel("vectorHits", vectorDocs.size());

        String types = results.stream()
                .map(r -> r.getContentType().name())
                .reduce((a, b) -> a + "," + b)
                .orElse("none");
        log.info("RAG retrieval tenantId={} question='{}' resultsFound={} types=[{}]", tenantId,
                question.length() > 50 ? question.substring(0, 50) + "..." : question,
                results.size(), types);

        if (results.isEmpty()) {
            trace.addWarning("emptyRetrieval");
            return "No specific information available.";
        }

        StringBuilder context = new StringBuilder();
        for (ContentEmbedding item : results) {
            context.append("--- ").append(item.getContentType()).append(" ---\n")
                    .append(item.getContentText())
                    .append("\n\n");
        }
        return context.toString();
    }

    private static long msSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
