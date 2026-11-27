package com.interviewme.aichat.lc4j.routing;

import com.interviewme.aichat.exception.LlmErrorResponseException;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.exception.UnresolvedModelServerException;

import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.util.IdentityHashMap;
import java.util.Map;

/**
 * Spec 053 L-006 (C4) — maps LangChain4j's typed provider exceptions to {@link LlmErrorCategory}.
 *
 * <p>LangChain4j's {@code ExceptionMapper} already turns an HTTP status into a typed exception
 * whose cause is the {@link HttpException} carrying the status, so the mapping is by type:
 * {@link RateLimitException} → RATE_LIMIT_QUOTA, {@link AuthenticationException} → AUTH,
 * {@link InternalServerException} → SERVER, {@link TimeoutException} /
 * {@link HttpTimeoutException} → TIMEOUT, any other 4xx {@link HttpException} → CLIENT.
 *
 * <p>Transport failures below the HTTP layer surface as a plain {@code RuntimeException} wrapping
 * the JDK exception (connection refused, unknown host); they map to TIMEOUT exactly as main's
 * {@code ResourceAccessException} did, so a dead endpoint still reads "unreachable" in alerts.
 * The cause chain is walked outermost-first; the first match wins.
 */
public final class Lc4jErrorClassifier {

    private Lc4jErrorClassifier() {
    }

    public static LlmErrorCategory classify(Throwable error) {
        Map<Throwable, Boolean> seen = new IdentityHashMap<>();
        for (Throwable t = error; t != null && seen.put(t, Boolean.TRUE) == null; t = t.getCause()) {
            LlmErrorCategory category = classifyOne(t);
            if (category != null) {
                return category;
            }
        }
        return LlmErrorCategory.UNKNOWN;
    }

    private static LlmErrorCategory classifyOne(Throwable t) {
        // main v1.93.1 — a 2xx whose body is an error (LlmResponseGuard) is its own category
        if (t instanceof LlmErrorResponseException) return LlmErrorCategory.ERROR_IN_BODY;
        if (t instanceof RateLimitException) return LlmErrorCategory.RATE_LIMIT_QUOTA;
        if (t instanceof AuthenticationException) return LlmErrorCategory.AUTH;
        if (t instanceof InternalServerException) return LlmErrorCategory.SERVER;
        if (t instanceof TimeoutException
                || t instanceof HttpTimeoutException
                || t instanceof HttpConnectTimeoutException
                || t instanceof SocketTimeoutException
                || t instanceof java.util.concurrent.TimeoutException
                || t instanceof ConnectException
                || t instanceof UnknownHostException
                || t instanceof UnresolvedAddressException
                || t instanceof UnresolvedModelServerException
                // main's RestClient wrapped every transport IOException (reset, EOF, ...) in a
                // ResourceAccessException, which classified as TIMEOUT; an unreadable body (a
                // Jackson parse error, also an IOException) was not a transport failure: UNKNOWN
                || (t instanceof java.io.IOException
                        && !(t instanceof com.fasterxml.jackson.core.JacksonException))) {
            return LlmErrorCategory.TIMEOUT;
        }
        if (t instanceof ModelNotFoundException || t instanceof InvalidRequestException) {
            return LlmErrorCategory.CLIENT;
        }
        if (t instanceof HttpException http) {
            int status = http.statusCode();
            if (status == 429) return LlmErrorCategory.RATE_LIMIT_QUOTA;
            if (status == 401 || status == 403) return LlmErrorCategory.AUTH;
            if (status >= 500) return LlmErrorCategory.SERVER;
            if (status >= 400) return LlmErrorCategory.CLIENT;
        }
        return null;
    }
}
