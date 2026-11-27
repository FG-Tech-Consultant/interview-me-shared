package com.interviewme.aichat.lc4j.routing;

import com.interviewme.aichat.exception.LlmErrorResponseException;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.aichat.resilience.LlmErrorClassifier;
import dev.langchain4j.exception.AuthenticationException;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.InvalidRequestException;
import dev.langchain4j.exception.LangChain4jException;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.internal.ExceptionMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.net.ConnectException;
import java.net.http.HttpTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 053 L-013 — classification of REAL LangChain4j exception instances (as its mapper builds them). */
class Lc4jErrorClassifierTest {

    /** What LangChain4j's own mapper throws for an HTTP status from a provider. */
    private static RuntimeException mapped(int status) {
        return ExceptionMapper.DEFAULT.mapException(new HttpException(status, "{\"error\":\"synthetic\"}"));
    }

    @Test
    void errorRelayedAsContent_isErrorInBody() {
        // main v1.93.1 — LlmResponseGuard's exception, bare or wrapped by the router
        var e = new LlmErrorResponseException("LLM returned an error as content: API Error: x");
        assertThat(Lc4jErrorClassifier.classify(e)).isEqualTo(LlmErrorCategory.ERROR_IN_BODY);
        assertThat(LlmErrorClassifier.classify(new LlmUnavailableException("AI service temporarily unavailable", e)))
                .isEqualTo(LlmErrorCategory.ERROR_IN_BODY);
    }

    @Test
    void mapsTheTypedExceptionsTheFrameworkThrows() {
        assertThat(mapped(429)).isInstanceOf(RateLimitException.class);
        assertThat(Lc4jErrorClassifier.classify(mapped(429))).isEqualTo(LlmErrorCategory.RATE_LIMIT_QUOTA);
        assertThat(mapped(401)).isInstanceOf(AuthenticationException.class);
        assertThat(Lc4jErrorClassifier.classify(mapped(401))).isEqualTo(LlmErrorCategory.AUTH);
        assertThat(Lc4jErrorClassifier.classify(mapped(403))).isEqualTo(LlmErrorCategory.AUTH);
        assertThat(mapped(500)).isInstanceOf(InternalServerException.class);
        assertThat(Lc4jErrorClassifier.classify(mapped(500))).isEqualTo(LlmErrorCategory.SERVER);
        assertThat(Lc4jErrorClassifier.classify(mapped(503))).isEqualTo(LlmErrorCategory.SERVER);
        assertThat(mapped(404)).isInstanceOf(ModelNotFoundException.class);
        assertThat(Lc4jErrorClassifier.classify(mapped(404))).isEqualTo(LlmErrorCategory.CLIENT);
        assertThat(mapped(400)).isInstanceOf(InvalidRequestException.class);
        assertThat(Lc4jErrorClassifier.classify(mapped(400))).isEqualTo(LlmErrorCategory.CLIENT);
        assertThat(Lc4jErrorClassifier.classify(mapped(408))).isEqualTo(LlmErrorCategory.TIMEOUT);
    }

    @Test
    void rawHttpExceptionIsClassifiedByStatus() {
        assertThat(Lc4jErrorClassifier.classify(new HttpException(429, "x"))).isEqualTo(LlmErrorCategory.RATE_LIMIT_QUOTA);
        assertThat(Lc4jErrorClassifier.classify(new HttpException(418, "x"))).isEqualTo(LlmErrorCategory.CLIENT);
        assertThat(Lc4jErrorClassifier.classify(new HttpException(502, "x"))).isEqualTo(LlmErrorCategory.SERVER);
    }

    @Test
    void timeoutsAndUnreachableEndpointsAreTimeout() {
        assertThat(Lc4jErrorClassifier.classify(new TimeoutException("read timed out"))).isEqualTo(LlmErrorCategory.TIMEOUT);
        assertThat(Lc4jErrorClassifier.classify(new TimeoutException(new HttpTimeoutException("request timed out"))))
                .isEqualTo(LlmErrorCategory.TIMEOUT);
        // what the JDK transport throws for a refused connection
        assertThat(Lc4jErrorClassifier.classify(new RuntimeException(new ConnectException("Connection refused"))))
                .isEqualTo(LlmErrorCategory.TIMEOUT);
        // any other transport IOException: main's ResourceAccessException → TIMEOUT
        assertThat(Lc4jErrorClassifier.classify(new RuntimeException(new java.io.IOException("Connection reset"))))
                .isEqualTo(LlmErrorCategory.TIMEOUT);
    }

    @Test
    void wrappedFailuresAreFoundThroughTheCauseChain() {
        RuntimeException wrapped = new LlmUnavailableException("AI service temporarily unavailable", mapped(429));
        assertThat(Lc4jErrorClassifier.classify(wrapped)).isEqualTo(LlmErrorCategory.RATE_LIMIT_QUOTA);
    }

    @Test
    void anythingElseIsUnknown() {
        assertThat(Lc4jErrorClassifier.classify(new LangChain4jException("parse error"))).isEqualTo(LlmErrorCategory.UNKNOWN);
        assertThat(Lc4jErrorClassifier.classify(new IllegalStateException("weird"))).isEqualTo(LlmErrorCategory.UNKNOWN);
    }

    @Test
    void publicClassifierDelegates_andStillReadsSpringWebExceptions() {
        assertThat(LlmErrorClassifier.classify(mapped(401))).isEqualTo(LlmErrorCategory.AUTH);
        assertThat(LlmErrorClassifier.classify(
                HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS, "q", null, null, null)))
                .isEqualTo(LlmErrorCategory.RATE_LIMIT_QUOTA);
        assertThat(LlmErrorClassifier.classify(new ResourceAccessException("timeout"))).isEqualTo(LlmErrorCategory.TIMEOUT);
        assertThat(LlmErrorClassifier.classify(new IllegalStateException("weird"))).isEqualTo(LlmErrorCategory.UNKNOWN);
    }
}
