package com.interviewme.config.llmresilience;

import com.interviewme.aichat.resilience.LlmResilience;
import com.interviewme.aichat.resilience.LlmResilienceMode;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 038 Phase 1 — annotation smoke test.
 *
 * <p>Confirms a sample controller method carrying {@link LlmResilience} can be
 * inspected via reflection at runtime. This is the simplest gate: if the
 * retention isn't {@code RUNTIME} the assertion fails.</p>
 */
class LlmResilienceAnnotationTest {

    @Test
    void annotation_is_visible_via_reflection_with_default_retry_after() throws Exception {
        Method method = SampleController.class.getDeclaredMethod("graceful");
        LlmResilience marker = method.getAnnotation(LlmResilience.class);
        assertThat(marker).isNotNull();
        assertThat(marker.value()).isEqualTo(LlmResilienceMode.GRACEFUL_FALLBACK);
        // default per LlmResilience#retryAfterSeconds()
        assertThat(marker.retryAfterSeconds()).isEqualTo(30);
        assertThat(marker.rationale()).isEqualTo("wizard must complete; manual entry valid UX");
    }

    @Test
    void annotation_overrides_retry_after_per_endpoint() throws Exception {
        Method method = SampleController.class.getDeclaredMethod("bubble");
        LlmResilience marker = method.getAnnotation(LlmResilience.class);
        assertThat(marker).isNotNull();
        assertThat(marker.value()).isEqualTo(LlmResilienceMode.BUBBLE_503);
        assertThat(marker.retryAfterSeconds()).isEqualTo(60);
    }

    @Test
    void unmarked_method_returns_null_annotation() throws Exception {
        Method method = SampleController.class.getDeclaredMethod("unmarked");
        LlmResilience marker = method.getAnnotation(LlmResilience.class);
        assertThat(marker).isNull();
    }

    /** Local fixture — never wired into Spring at test-time. */
    @RestController
    @SuppressWarnings("unused")
    static class SampleController {

        @PostMapping("/api/test/sample/graceful")
        @LlmResilience(
                value = LlmResilienceMode.GRACEFUL_FALLBACK,
                rationale = "wizard must complete; manual entry valid UX")
        String graceful() {
            return "ok";
        }

        @PostMapping("/api/test/sample/bubble")
        @LlmResilience(
                value = LlmResilienceMode.BUBBLE_503,
                retryAfterSeconds = 60,
                rationale = "async export, coins refund on failure")
        String bubble() {
            return "ok";
        }

        @PostMapping("/api/test/sample/unmarked")
        String unmarked() {
            return "ok";
        }
    }
}
