package com.interviewme.config.llmresilience;

import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.resilience.LlmResilience;
import com.interviewme.aichat.resilience.LlmResilienceMode;
import com.interviewme.config.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import java.lang.reflect.Method;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 038 Phase 1 — verifies the {@code LlmUnavailableException} → 503
 * mapping carries the {@code Retry-After} header (default 30s) and a
 * {@code retryAfter} body field, and that a per-endpoint
 * {@code @LlmResilience(retryAfterSeconds=N)} override is honored.
 */
class GlobalExceptionHandlerLlmUnavailableTest {

    private GlobalExceptionHandler handler;

    @BeforeEach
    void setUp() {
        handler = new GlobalExceptionHandler();
        // Mirror the @Value-injected default. Production wiring uses Spring;
        // here we set it directly because we instantiate the handler.
        ReflectionTestUtils.setField(handler, "defaultRetryAfterSeconds", 30);
    }

    @Test
    void returns_503_with_default_retry_after_when_no_handler_in_request() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/ai/sample");
        LlmUnavailableException ex = new LlmUnavailableException("upstream timeout");

        ResponseEntity<Map<String, Object>> response = handler.handleLlmUnavailableException(ex, request);

        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("30");
        Map<String, Object> body = response.getBody();
        assertThat(body).isNotNull();
        assertThat(body.get("status")).isEqualTo(503);
        assertThat(body.get("error")).isEqualTo("Service Unavailable");
        assertThat(body.get("code")).isEqualTo("LLM_UNAVAILABLE");
        assertThat(body.get("retryAfter")).isEqualTo(30);
    }

    @Test
    void honors_per_endpoint_retry_after_override() throws Exception {
        Method bubbleMethod = SampleEndpoints.class.getDeclaredMethod("bubbleSixty");
        HandlerMethod hm = new HandlerMethod(new SampleEndpoints(), bubbleMethod);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/ai/bubble-60");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, hm);

        LlmUnavailableException ex = new LlmUnavailableException("upstream timeout");
        ResponseEntity<Map<String, Object>> response = handler.handleLlmUnavailableException(ex, request);

        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("60");
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().get("retryAfter")).isEqualTo(60);
    }

    @Test
    void uses_default_retry_after_when_endpoint_is_graceful_only() throws Exception {
        // GRACEFUL_FALLBACK endpoints don't set retryAfter; the bubble path
        // here shouldn't be hit in PROD, but defensively returns the default.
        Method gracefulMethod = SampleEndpoints.class.getDeclaredMethod("gracefulFallback");
        HandlerMethod hm = new HandlerMethod(new SampleEndpoints(), gracefulMethod);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/ai/graceful");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, hm);

        LlmUnavailableException ex = new LlmUnavailableException("upstream timeout");
        ResponseEntity<Map<String, Object>> response = handler.handleLlmUnavailableException(ex, request);

        // Still 503; @LlmResilience(retryAfterSeconds=...) defaults to 30 on the annotation,
        // so the override path will return 30 too. The point is the fallback chain works.
        assertThat(response.getStatusCode().value()).isEqualTo(503);
        assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("30");
    }

    @RestController
    @SuppressWarnings("unused")
    static class SampleEndpoints {
        @PostMapping("/api/v1/ai/bubble-60")
        @LlmResilience(value = LlmResilienceMode.BUBBLE_503, retryAfterSeconds = 60,
                rationale = "test fixture — exports tier")
        public String bubbleSixty() { return "ok"; }

        @PostMapping("/api/v1/ai/graceful")
        @LlmResilience(value = LlmResilienceMode.GRACEFUL_FALLBACK,
                rationale = "test fixture — graceful")
        public String gracefulFallback() { return "ok"; }
    }
}
