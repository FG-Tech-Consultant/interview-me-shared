package com.interviewme.aichat.lc4j.rag;

import com.interviewme.aichat.service.RagTrace;
import dev.langchain4j.rag.AugmentationRequest;
import dev.langchain4j.rag.AugmentationResult;
import dev.langchain4j.rag.RetrievalAugmentor;
import lombok.extern.slf4j.Slf4j;

import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/**
 * Spec 053 L-026 (C12) — a {@link RetrievalAugmentor} that tries its steps in order and falls back
 * to the next one when a step throws. LangChain4j has no fallback chain, so main's is encoded here:
 * <pre>
 *   default:  ADVANCED_FULL | HYBRID_GRAPH(_RERANK)  →  HYBRID(_RERANK)  →  QUERY_ROUTING → SIMPLE  (or SIMPLE)
 *   explicit: &lt;strategy&gt;  →  SIMPLE
 * </pre>
 * Each step sets the trace's resolved path before it runs; a failure is recorded with
 * {@code markFallback("<label> failed: <message>")}, as on main. The last step is not guarded.
 */
@Slf4j
public final class FallbackRetrievalAugmentor implements RetrievalAugmentor {

    /**
     * @param resolvedPath trace path set before the step runs ({@code null} = leave it)
     * @param failureLabel prefix of the fallback reason
     */
    public record Step(String resolvedPath, String failureLabel, RetrievalAugmentor augmentor) {
    }

    private final List<Step> steps;

    public FallbackRetrievalAugmentor(List<Step> steps) {
        if (steps.isEmpty()) {
            throw new IllegalArgumentException("at least one step");
        }
        this.steps = List.copyOf(steps);
    }

    @Override
    public AugmentationResult augment(AugmentationRequest request) {
        RagRun run = RagRun.current();
        RagTrace trace = run != null ? run.trace() : new RagTrace();
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            if (step.resolvedPath() != null) {
                trace.setResolvedPath(step.resolvedPath());
            }
            if (run != null) {
                run.resetAttempt();
            }
            if (i == steps.size() - 1) {
                return step.augmentor().augment(request);
            }
            try {
                return step.augmentor().augment(request);
            } catch (RuntimeException e) {
                String message = rootMessage(e);
                log.warn("RAG step {} failed, falling back: {}", step.failureLabel(), message);
                trace.markFallback(step.failureLabel() + " failed: " + message);
            }
        }
        throw new IllegalStateException("unreachable");
    }

    /** The augmentors run on a direct executor; unwrap the future wrapper to report the real cause. */
    static String rootMessage(Throwable e) {
        Throwable t = e;
        while ((t instanceof CompletionException || t instanceof ExecutionException) && t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage();
    }
}
