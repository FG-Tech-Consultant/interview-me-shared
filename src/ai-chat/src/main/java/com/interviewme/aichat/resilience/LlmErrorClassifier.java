package com.interviewme.aichat.resilience;

import com.interviewme.aichat.exception.LlmErrorResponseException;
import com.interviewme.aichat.lc4j.routing.Lc4jErrorClassifier;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Spec 048 — maps raw client exceptions to {@link LlmErrorCategory}. Kept static
 * and dependency-free so both the router and tests can use it directly.
 *
 * <p>Spec 053 L-006 — on the LangChain4j branch the provider exceptions are LangChain4j's, so
 * classification delegates to {@link Lc4jErrorClassifier}. Spring web-client exceptions are still
 * recognised (cause-chain walk) for callers outside the LLM stack that hand them in.
 */
public final class LlmErrorClassifier {

    private LlmErrorClassifier() {
    }

    public static LlmErrorCategory classify(Throwable error) {
        LlmErrorCategory lc4j = Lc4jErrorClassifier.classify(error);
        if (lc4j != LlmErrorCategory.UNKNOWN) {
            return lc4j;
        }
        Throwable current = error;
        while (current != null) {
            if (current instanceof LlmErrorResponseException) {
                return LlmErrorCategory.ERROR_IN_BODY;
            }
            if (current instanceof RestClientResponseException http) {
                int status = http.getStatusCode().value();
                if (status == 429) return LlmErrorCategory.RATE_LIMIT_QUOTA;
                if (status == 401 || status == 403) return LlmErrorCategory.AUTH;
                if (status >= 500) return LlmErrorCategory.SERVER;
                if (status >= 400) return LlmErrorCategory.CLIENT;
            }
            if (current instanceof ResourceAccessException) {
                return LlmErrorCategory.TIMEOUT;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return LlmErrorCategory.UNKNOWN;
    }
}
