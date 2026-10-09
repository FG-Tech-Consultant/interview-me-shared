package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.lc4j.query.routing.ProfileQueryRouter;
import com.interviewme.aichat.lc4j.retrieval.ContentEmbeddingStore;
import com.interviewme.aichat.lc4j.retrieval.DocumentChunkStore;
import com.interviewme.aichat.lc4j.routing.LlmCallContext;
import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.repository.DocumentChunkRepository;
import com.interviewme.aichat.service.GraphRagService;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagTrace;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.rag.AugmentationRequest;
import dev.langchain4j.rag.RetrievalAugmentor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Spec 053 L-026 (C12) — the RAG pipeline behind {@code RagService}, on LangChain4j retrieval
 * augmentors ({@link AugmentorRegistry}) and {@link FallbackRetrievalAugmentor}.
 *
 * <p>One call = one {@link AugmentationRequest} for the visitor's question, whose metadata carries
 * the tenant as an invocation parameter. The augmentor leaves the user message untouched; the
 * context string (identical to main's) is what this pipeline returns, for the SYSTEM prompt. The
 * call runs inside an {@link LlmCallContext} scope for the tenant, so the RAG side-calls (re-rank,
 * multi-query, HyDE, compression, routing) are attributed like main's
 * {@code completeWithRequest(tenantId, ..)}.
 */
@Component
@Slf4j
public class LangChain4jRagPipeline {

    private final AiProperties ai;
    private final LlmRouterService router;
    private final AugmentorRegistry registry;

    @Autowired
    public LangChain4jRagPipeline(AiProperties ai, LlmRouterService router, GraphRagService graph,
                                  ContentEmbeddingStore ceStore, DocumentChunkStore chunkStore,
                                  DocumentChunkRepository chunkRepository,
                                  ObjectProvider<EmbeddingModel> embeddingModel,
                                  ObjectProvider<ProfileQueryRouter> queryRouter) {
        this(ai, router, new AugmentorRegistry(ai, router, graph, ceStore, chunkStore, chunkRepository,
                embeddingModel.getIfAvailable(), queryRouter.getIfAvailable()));
    }

    public LangChain4jRagPipeline(AiProperties ai, LlmRouterService router, AugmentorRegistry registry) {
        this.ai = ai;
        this.router = router;
        this.registry = registry;
    }

    public AugmentorRegistry registry() {
        return registry;
    }

    /** Main's default chain: advanced (flags) or hybrid+graph → hybrid → query routing / simple. */
    public String retrieveContext(Long tenantId, String question, RagTrace trace, RagOptions opts) {
        trace.setStrategy("DEFAULT");
        // v1.86.0 — multi-query / HyDE / compression are config-gated; any of them re-routes the
        // default path through the advanced pipeline (which honors the same flags per stage).
        AiProperties.RagConfig rag = ai.getRag();
        boolean advanced = rag.isMultiQueryEnabled() || rag.isCompressionEnabled() || rag.isHydeEnabled()
                || opts.hydeOverride();
        // v1.88.2 — the default path re-ranks only when enabled or forced by the test-mode toggle.
        boolean rerank = rag.isRerankEnabled() || opts.rerankOnDefault();

        List<FallbackRetrievalAugmentor.Step> steps = new ArrayList<>();
        if (advanced) {
            steps.add(new FallbackRetrievalAugmentor.Step("ADVANCED_FULL", "advanced",
                    registry.get(RagStrategy.ADVANCED_FULL)));
        } else {
            steps.add(new FallbackRetrievalAugmentor.Step(rerank ? "HYBRID_GRAPH_RERANK" : "HYBRID_GRAPH",
                    "hybridGraph", rerank ? registry.get(RagStrategy.HYBRID_GRAPH_RERANK) : registry.hybridGraph()));
        }
        steps.add(new FallbackRetrievalAugmentor.Step(rerank ? "HYBRID_RERANK" : "HYBRID", "hybrid",
                registry.get(rerank ? RagStrategy.HYBRID_RERANK : RagStrategy.HYBRID)));
        steps.add(new FallbackRetrievalAugmentor.Step(null, "last resort", lastResort()));
        return run(tenantId, question, trace, opts, false, new FallbackRetrievalAugmentor(steps));
    }

    /** Explicit test-mode strategy; a failing strategy degrades to SIMPLE. */
    public String retrieveWithStrategy(Long tenantId, String question, RagStrategy strategy, RagTrace trace,
                                       RagOptions opts) {
        trace.setStrategy(strategy.name());
        RetrievalAugmentor chain = new FallbackRetrievalAugmentor(List.of(
                new FallbackRetrievalAugmentor.Step(strategy.name(), "strategy " + strategy, registry.get(strategy)),
                new FallbackRetrievalAugmentor.Step("SIMPLE", "simple", registry.get(RagStrategy.SIMPLE))));
        // Explicit ADVANCED_FULL forces multi-query + compression regardless of the config flags.
        return run(tenantId, question, trace, opts, strategy == RagStrategy.ADVANCED_FULL, chain);
    }

    /** QUERY_ROUTING (falling back to SIMPLE) when a router exists, else SIMPLE. */
    private RetrievalAugmentor lastResort() {
        RetrievalAugmentor simple = registry.get(RagStrategy.SIMPLE);
        if (registry.queryRouting() == null) {
            return new FallbackRetrievalAugmentor(List.of(new FallbackRetrievalAugmentor.Step("SIMPLE", "simple", simple)));
        }
        return new FallbackRetrievalAugmentor(List.of(
                new FallbackRetrievalAugmentor.Step("QUERY_ROUTING", "query routing", registry.queryRouting()),
                new FallbackRetrievalAugmentor.Step("SIMPLE", "simple", simple)));
    }

    private String run(Long tenantId, String question, RagTrace trace, RagOptions opts, boolean forceFull,
                       RetrievalAugmentor augmentor) {
        if (tenantId == null || question == null || question.isBlank()) {
            trace.addWarning("emptyRetrieval");
            return RagContextRenderer.EMPTY;
        }
        RagOptions options = opts != null ? opts : RagOptions.defaults();
        try (RagRun.Scope scope = RagRun.open(tenantId, question, trace, options, forceFull, rerankProvider(options));
             LlmCallContext.Scope ignored = LlmCallContext.open(tenantId, null, null, LlmSource.PLATFORM_PROXY, null)) {
            UserMessage message = UserMessage.from(question);
            augmentor.augment(new AugmentationRequest(message, RagQueries.metadata(message, tenantId)));
            String context = scope.run().context();
            return context != null ? context : RagContextRenderer.EMPTY;
        }
    }

    /** Spec 047 — rerank provider: fast local model by default, the answer model on "rerank on default". */
    private String rerankProvider(RagOptions opts) {
        if (opts.rerankOnDefault()) return ai.getDefaultProvider();
        String p = ai.getRag().getRerankProvider();
        return (p != null && !p.isBlank() && router.hasProvider(p)) ? p : ai.getDefaultProvider();
    }
}
