package com.interviewme.aichat.service;

import com.interviewme.aichat.dto.RagOptions;
import com.interviewme.aichat.model.RagStrategy;
import com.interviewme.aichat.springai.rag.SpringAiRagPipeline;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Retrieval-augmented context for the profile chat.
 *
 * <p>Spec 053 S-026 — on {@code impl/spring-ai} the pipeline is {@link SpringAiRagPipeline}
 * (Spring AI RAG components: query expansion / transformation, a hybrid
 * {@code DocumentRetriever} over {@code VectorStore} adapters, an RRF {@code DocumentJoiner},
 * {@code DocumentPostProcessor}s and a {@code QueryAugmenter}). The public API, the strategy
 * fallback chain, the {@link RagTrace} and the returned context string are main's.
 */
@Service
@Slf4j
public class RagService {

    private final SpringAiRagPipeline pipeline;
    private final RagasEvaluationService ragasService;

    public RagService(SpringAiRagPipeline pipeline, RagasEvaluationService ragasService) {
        this.pipeline = pipeline;
        this.ragasService = ragasService;
    }

    @Transactional(readOnly = true)
    public String retrieveContext(Long tenantId, String question) {
        return retrieveContext(tenantId, question, new RagTrace());
    }

    /**
     * Spec 043 — trace-aware default pipeline (advanced → hybrid+graph → hybrid → routing /
     * simple). The {@link RagTrace} records the resolved path and every stage's artifacts.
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

    /** Spec 042/043 — explicit strategy (test-mode selector); a failing strategy degrades to SIMPLE. */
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
