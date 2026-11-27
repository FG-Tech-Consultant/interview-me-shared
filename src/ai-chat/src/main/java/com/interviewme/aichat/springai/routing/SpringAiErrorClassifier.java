package com.interviewme.aichat.springai.routing;

import com.interviewme.aichat.exception.LlmErrorResponseException;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientResponseException;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Spec 053 S-006 (C4) — maps Spring AI provider failures to {@link LlmErrorCategory}.
 *
 * <p>Spring AI 1.1's default {@code ResponseErrorHandler} throws
 * {@link NonTransientAiException} for 4xx and {@link TransientAiException} for 5xx, and
 * carries the HTTP status only in the message text ({@code "429 - {...}"}). The status is
 * therefore parsed from the message prefix. This is weaker than LangChain4j's typed
 * exceptions (see COMPARISON.md).
 *
 * <p>Rules, first match on the cause chain wins:
 * <ul>
 *   <li>{@link LlmErrorResponseException} (a 2xx whose body is a provider error, see
 *       {@code LlmResponseGuard}) → ERROR_IN_BODY, as on {@code main};</li>
 *   <li>{@code NonTransientAiException} / {@code TransientAiException} with a status prefix:
 *       401/403 → AUTH, 429 → RATE_LIMIT_QUOTA, other 4xx → CLIENT, 5xx → SERVER;</li>
 *   <li>{@code TransientAiException} without a status → SERVER;</li>
 *   <li>Google GenAI {@code ApiException} (Gemini) → the same status rules on its code;</li>
 *   <li>{@code RestClientResponseException} (a model built with Spring's default error handler) → the same status rules;</li>
 *   <li>{@code ResourceAccessException} (connect refused, socket timeout), {@code SocketTimeoutException},
 *       {@code ConnectException}, {@code TimeoutException} → TIMEOUT (main's "unreachable" bucket);</li>
 *   <li>anything else → UNKNOWN (for example a 200 whose body is not a completion).</li>
 * </ul>
 */
public final class SpringAiErrorClassifier {

    private static final Pattern STATUS_PREFIX = Pattern.compile("^\\s*(\\d{3})\\b");

    private SpringAiErrorClassifier() {
    }

    public static LlmErrorCategory classify(Throwable error) {
        Throwable current = error;
        int depth = 0;
        while (current != null && depth++ < 32) {
            if (current instanceof LlmErrorResponseException) {
                return LlmErrorCategory.ERROR_IN_BODY;
            }
            if (current instanceof NonTransientAiException || current instanceof TransientAiException) {
                Integer status = statusOf(current.getMessage());
                if (status != null) {
                    return byStatus(status);
                }
                if (current instanceof TransientAiException) {
                    return LlmErrorCategory.SERVER;
                }
            }
            if (current instanceof com.google.genai.errors.ApiException api && api.code() >= 400) {
                return byStatus(api.code());
            }
            if (current instanceof RestClientResponseException http) {
                int status = http.getStatusCode().value();
                if (status >= 400) {
                    return byStatus(status);
                }
            }
            if (current instanceof ResourceAccessException
                    || current instanceof java.net.SocketTimeoutException
                    || current instanceof java.net.ConnectException
                    || current instanceof java.net.http.HttpTimeoutException
                    || current instanceof java.util.concurrent.TimeoutException) {
                return LlmErrorCategory.TIMEOUT;
            }
            current = current.getCause() == current ? null : current.getCause();
        }
        return LlmErrorCategory.UNKNOWN;
    }

    /** HTTP status at the start of a Spring AI error message ({@code "401 - {...}"}), or null. */
    public static Integer statusOf(String message) {
        if (message == null) return null;
        Matcher m = STATUS_PREFIX.matcher(message);
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    static LlmErrorCategory byStatus(int status) {
        if (status == 429) return LlmErrorCategory.RATE_LIMIT_QUOTA;
        if (status == 401 || status == 403) return LlmErrorCategory.AUTH;
        if (status >= 500) return LlmErrorCategory.SERVER;
        if (status >= 400) return LlmErrorCategory.CLIENT;
        return LlmErrorCategory.UNKNOWN;
    }
}
