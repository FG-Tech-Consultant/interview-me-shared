package com.interviewme.aichat.resilience;

import com.interviewme.aichat.springai.routing.SpringAiErrorClassifier;

/**
 * Spec 048 — maps raw provider exceptions to {@link LlmErrorCategory}. Kept static and
 * dependency-free so both the router and tests can use it directly.
 *
 * <p>Spec 053 S-006 — on {@code impl/spring-ai} the mapping lives in
 * {@link SpringAiErrorClassifier} (Spring AI exception types); this class keeps its public
 * API for existing callers ({@code ByokAwareLlmRouter.mapErrorCode}, the router).
 */
public final class LlmErrorClassifier {

    private LlmErrorClassifier() {
    }

    public static LlmErrorCategory classify(Throwable error) {
        return SpringAiErrorClassifier.classify(error);
    }
}
