package com.interviewme.config.llmresilience;

import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.resilience.LlmResilience;
import com.interviewme.aichat.resilience.LlmResilienceMode;
import com.interviewme.config.GlobalExceptionHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerMapping;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 038 Phase 1 — WARN-on-leak.
 *
 * <p>When the matched controller method is annotated
 * {@code @LlmResilience(GRACEFUL_FALLBACK)}, the controller / its service was
 * supposed to catch {@code LlmUnavailableException} and return a degraded
 * 200. Hitting {@link GlobalExceptionHandler#handleLlmUnavailableException}
 * is therefore a regression. The handler still returns 503 (don't silently
 * mask), but emits a WARN naming the endpoint so observability surfaces the
 * leak per Plan §3.3 / spec brief WARN-on-leak.</p>
 */
@ExtendWith(OutputCaptureExtension.class)
class WarnOnLeakTest {

    private GlobalExceptionHandler handler;

    @BeforeEach
    void setUp() {
        handler = new GlobalExceptionHandler();
        ReflectionTestUtils.setField(handler, "defaultRetryAfterSeconds", 30);
    }

    @Test
    void warns_when_graceful_endpoint_leaks_llm_unavailable(CapturedOutput output) throws Exception {
        Method gracefulMethod = LeakingController.class.getDeclaredMethod("gracefulButLeaks");
        HandlerMethod hm = new HandlerMethod(new LeakingController(), gracefulMethod);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/ai/leak");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, hm);

        handler.handleLlmUnavailableException(
                new LlmUnavailableException("upstream timeout"), request);

        assertThat(output.getOut())
                .contains("graceful endpoint leaked LlmUnavailableException to handler")
                .contains("POST")
                .contains("/api/v1/ai/leak");
    }

    @Test
    void no_leak_warn_for_bubble_endpoint(CapturedOutput output) throws Exception {
        Method bubbleMethod = LeakingController.class.getDeclaredMethod("bubble");
        HandlerMethod hm = new HandlerMethod(new LeakingController(), bubbleMethod);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/ai/bubble");
        request.setAttribute(HandlerMapping.BEST_MATCHING_HANDLER_ATTRIBUTE, hm);

        handler.handleLlmUnavailableException(
                new LlmUnavailableException("upstream timeout"), request);

        assertThat(output.getOut())
                .doesNotContain("graceful endpoint leaked LlmUnavailableException");
    }

    @RestController
    @SuppressWarnings("unused")
    static class LeakingController {
        @PostMapping("/api/v1/ai/leak")
        @LlmResilience(value = LlmResilienceMode.GRACEFUL_FALLBACK,
                rationale = "graceful — but bug in service forgot to catch")
        public String gracefulButLeaks() { return "ok"; }

        @PostMapping("/api/v1/ai/bubble")
        @LlmResilience(value = LlmResilienceMode.BUBBLE_503, retryAfterSeconds = 30,
                rationale = "bubble path — leak warn must NOT fire")
        public String bubble() { return "ok"; }
    }
}
