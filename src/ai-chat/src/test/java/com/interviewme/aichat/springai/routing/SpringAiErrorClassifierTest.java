package com.interviewme.aichat.springai.routing;

import com.google.genai.errors.ClientException;
import com.google.genai.errors.ServerException;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.aichat.resilience.LlmErrorClassifier;
import org.junit.jupiter.api.Test;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;

import java.net.ConnectException;
import java.net.SocketTimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 S-013 — {@link SpringAiErrorClassifier} on real exception instances, in the
 * exact shapes Spring AI 1.1's {@code RetryUtils.DEFAULT_RESPONSE_ERROR_HANDLER} produces
 * ({@code "<status> - <body>"}).
 */
class SpringAiErrorClassifierTest {

    @Test
    void nonTransient_statusPrefix() {
        assertThat(classify(new NonTransientAiException("401 - {\"error\":\"not logged in\"}"))).isEqualTo(LlmErrorCategory.AUTH);
        assertThat(classify(new NonTransientAiException("403 - forbidden"))).isEqualTo(LlmErrorCategory.AUTH);
        assertThat(classify(new NonTransientAiException("429 - rate limited"))).isEqualTo(LlmErrorCategory.RATE_LIMIT_QUOTA);
        assertThat(classify(new NonTransientAiException("404 - no such model"))).isEqualTo(LlmErrorCategory.CLIENT);
        assertThat(classify(new NonTransientAiException("400 - bad request"))).isEqualTo(LlmErrorCategory.CLIENT);
    }

    @Test
    void transient_isServer() {
        assertThat(classify(new TransientAiException("500 - boom"))).isEqualTo(LlmErrorCategory.SERVER);
        assertThat(classify(new TransientAiException("503 - overloaded"))).isEqualTo(LlmErrorCategory.SERVER);
        assertThat(classify(new TransientAiException("upstream hiccup"))).isEqualTo(LlmErrorCategory.SERVER);
    }

    @Test
    void nonTransientWithoutStatus_isUnknown() {
        assertThat(classify(new NonTransientAiException("tool failed"))).isEqualTo(LlmErrorCategory.UNKNOWN);
    }

    @Test
    void ioFailures_areTimeout() {
        assertThat(classify(new ResourceAccessException("I/O error",
                new SocketTimeoutException("Read timed out")))).isEqualTo(LlmErrorCategory.TIMEOUT);
        assertThat(classify(new ResourceAccessException("I/O error",
                new ConnectException("Connection refused")))).isEqualTo(LlmErrorCategory.TIMEOUT);
        assertThat(classify(new RuntimeException(new ResourceAccessException("nested")))).isEqualTo(LlmErrorCategory.TIMEOUT);
    }

    @Test
    void geminiApiExceptions_useTheirCode() {
        assertThat(classify(new ClientException(429, "RESOURCE_EXHAUSTED", "quota"))).isEqualTo(LlmErrorCategory.RATE_LIMIT_QUOTA);
        assertThat(classify(new ClientException(403, "PERMISSION_DENIED", "key"))).isEqualTo(LlmErrorCategory.AUTH);
        assertThat(classify(new RuntimeException("Failed to generate content",
                new ServerException(500, "INTERNAL", "boom")))).isEqualTo(LlmErrorCategory.SERVER);
    }

    @Test
    void springRestClientExceptions_stillMap() {
        assertThat(classify(HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS, "q", null, null, null)))
                .isEqualTo(LlmErrorCategory.RATE_LIMIT_QUOTA);
        assertThat(classify(HttpClientErrorException.create(HttpStatus.UNAUTHORIZED, "a", null, null, null)))
                .isEqualTo(LlmErrorCategory.AUTH);
        assertThat(classify(HttpServerErrorException.create(HttpStatus.SERVICE_UNAVAILABLE, "s", null, null, null)))
                .isEqualTo(LlmErrorCategory.SERVER);
        assertThat(classify(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "m", null, null, null)))
                .isEqualTo(LlmErrorCategory.CLIENT);
    }

    @Test
    void parseFailures_andOthers_areUnknown() {
        assertThat(classify(new RestClientException("Error while extracting response"))).isEqualTo(LlmErrorCategory.UNKNOWN);
        assertThat(classify(new IllegalStateException("weird"))).isEqualTo(LlmErrorCategory.UNKNOWN);
        assertThat(classify(null)).isEqualTo(LlmErrorCategory.UNKNOWN);
    }

    @Test
    void facadeClassifierDelegates() {
        RuntimeException e = new NonTransientAiException("429 - x");
        assertThat(LlmErrorClassifier.classify(e)).isEqualTo(SpringAiErrorClassifier.classify(e));
    }

    @Test
    void statusOf_parsesOnlyALeadingStatus() {
        assertThat(SpringAiErrorClassifier.statusOf("401 - nope")).isEqualTo(401);
        assertThat(SpringAiErrorClassifier.statusOf("error 401")).isNull();
        assertThat(SpringAiErrorClassifier.statusOf(null)).isNull();
    }

    private static LlmErrorCategory classify(Throwable t) {
        return SpringAiErrorClassifier.classify(t);
    }
}
