package com.interviewme.aichat.resilience;

import com.interviewme.aichat.exception.LlmErrorResponseException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Spec 048 — maps raw client exceptions to {@link LlmErrorCategory}. Kept static
 * and dependency-free so both the router and tests can use it directly.
 */
public final class LlmErrorClassifier {

    private LlmErrorClassifier() {
    }

    public static LlmErrorCategory classify(Throwable error) {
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
            if (current instanceof ResourceAccessException
                    || current instanceof java.net.SocketTimeoutException
                    || current instanceof java.net.ConnectException
                    || current instanceof java.util.concurrent.TimeoutException) {
                return LlmErrorCategory.TIMEOUT;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return LlmErrorCategory.UNKNOWN;
    }
}
