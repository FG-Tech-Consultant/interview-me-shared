package com.interviewme.aichat.service;

import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.lc4j.rag.LangChain4jRagPipeline;
import com.interviewme.aichat.model.RagStrategy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * RAG retrieval facade (Spec 053 stable port): same public methods and output as on main —
 * {@code "--- TYPE ---"} blocks, optional {@code --- Graph Context ---}, or the sentinel
 * {@code "No specific information available."}.
 *
 * <p>Spec 053 L-026 — backed by {@link LangChain4jRagPipeline}: one LangChain4j
 * {@code RetrievalAugmentor} per strategy plus main's fallback chain
 * (ADVANCED_FULL → HYBRID_GRAPH(_RERANK) → HYBRID(_RERANK) → QUERY_ROUTING / SIMPLE).
 */
@Service
@Slf4j
public class RagService {

    private final LangChain4jRagPipeline pipeline;
    private final RagasEvaluationService ragasService;
    /**
     * Not called directly: the pipeline's LLM side-calls go through {@code router.chatModel(..)}.
     * Kept as a constructor dependency so {@code LlmResilienceContractValidator} still sees this
     * service as LLM-reaching at depth 1 (plan C21: every LLM-reaching service keeps it).
     */
    @SuppressWarnings("unused")
    private final LlmRouterService llmRouter;

    public RagService(LangChain4jRagPipeline pipeline, RagasEvaluationService ragasService, LlmRouterService llmRouter) {
        this.pipeline = pipeline;
        this.ragasService = ragasService;
        this.llmRouter = llmRouter;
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
        return pipeline.retrieveContext(tenantId, question, trace, opts);
    }

    /**
     * Spec 042 — explicit strategy dispatch for the test-mode strategy selector.
     * Spec 043 — trace-aware; a failing strategy degrades to simple vector retrieval.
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
        return pipeline.retrieveWithStrategy(tenantId, question, strategy, trace, opts);
    }

    /**
     * Triggers async RAGAS evaluation after a response is generated.
     * Call this from the chat service after sending the response.
     */
    @Async
    public void evaluateAsync(Long tenantId, String question, String context, String answer) {
        ragasService.evaluate(tenantId, question, context, answer);
    }
}
