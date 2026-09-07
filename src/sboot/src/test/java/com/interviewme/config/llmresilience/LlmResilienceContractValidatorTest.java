package com.interviewme.config.llmresilience;

import com.interviewme.aichat.resilience.LlmResilience;
import com.interviewme.aichat.resilience.LlmResilienceMode;
import com.interviewme.config.LlmResilienceContractValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spec 038 Phase 1 — boots a tiny {@link AnnotationConfigApplicationContext}
 * with a fake {@code LlmRouterService} bean and a controller that injects it,
 * runs the validator, and asserts the WARN log line is emitted in
 * fail-on-unmarked=false mode AND boot fails when fail-on-unmarked=true.
 *
 * <p>Avoids a full {@code @SpringBootTest} (cost) by exercising the validator
 * against a hand-built context — the same {@code ConfigurableListableBeanFactory}
 * + {@code BeanFactory#getDependenciesForBean} contract is used as in PROD.</p>
 */
@ExtendWith(OutputCaptureExtension.class)
class LlmResilienceContractValidatorTest {

    @Test
    void warns_when_unmarked_controller_reaches_llm_router(CapturedOutput output) {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.register(
                    LlmRouterService.class,
                    UnmarkedAiService.class,
                    UnmarkedAiController.class,
                    LlmResilienceContractValidator.class);
            ctx.refresh();

            // ContextRefreshedEvent fires automatically on refresh().
            // Validator should have logged.
            assertThat(output.getOut())
                    .contains("LLM_RESILIENCE_MISSING")
                    .contains("UnmarkedAiController")
                    .contains("ask");
            // Boot did NOT fail (default fail-on-unmarked=false).
            assertThat(ctx.isActive()).isTrue();
        }
    }

    @Test
    void no_warn_when_controller_is_properly_annotated(CapturedOutput output) {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.register(
                    LlmRouterService.class,
                    AnnotatedAiService.class,
                    AnnotatedAiController.class,
                    LlmResilienceContractValidator.class);
            ctx.refresh();

            assertThat(output.getOut()).doesNotContain("LLM_RESILIENCE_MISSING");
            assertThat(output.getOut()).contains("llm_resilience_validator OK");
        }
    }

    @Test
    void no_warn_when_controller_has_no_llm_dependency(CapturedOutput output) {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            // No FakeLlmRouterService bean registered. The controller does not
            // transitively reach an LLM type, so it must NOT be flagged.
            ctx.register(NonAiController.class, LlmResilienceContractValidator.class);
            ctx.refresh();

            assertThat(output.getOut()).doesNotContain("LLM_RESILIENCE_MISSING");
        }
    }

    @Test
    void fails_boot_when_fail_on_unmarked_is_true() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.register(
                    LlmRouterService.class,
                    UnmarkedAiService.class,
                    UnmarkedAiController.class);
            ctx.refresh();

            LlmResilienceContractValidator validator = new LlmResilienceContractValidator();
            validator.setFailOnUnmarked(true);

            // Invoke directly with a manually-built event to keep the test
            // free of refresh-ordering subtleties.
            assertThatThrownBy(() ->
                    validator.onApplicationEvent(new ContextRefreshedEvent(ctx)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("LLM resilience contract violations")
                    .hasMessageContaining("UnmarkedAiController");
        }
    }

    // ---- fixtures (named with simple-class-name "LlmRouterService" so the validator's
    //      simple-class-name match catches it) ---------------------------------

    /**
     * Stand-in for the real {@code LlmRouterService}. The validator matches
     * dependency target types by simple class name
     * ({@code "LlmRouterService"}) — a local nested class with the same simple
     * name is enough to trip the heuristic without dragging in {@code ai-chat}
     * Spring beans.
     */
    @Service
    static class LlmRouterService {
        // marker bean — intentionally empty.
    }

    @Service
    static class UnmarkedAiService {
        @SuppressWarnings("unused")
        private final LlmRouterService router;
        UnmarkedAiService(LlmRouterService router) { this.router = router; }
    }

    @RestController
    static class UnmarkedAiController {
        @SuppressWarnings("unused")
        private final UnmarkedAiService service;
        UnmarkedAiController(UnmarkedAiService service) { this.service = service; }

        @PostMapping("/api/test/ask")
        public String ask() { return "ok"; }
    }

    @Service
    static class AnnotatedAiService {
        @SuppressWarnings("unused")
        private final LlmRouterService router;
        AnnotatedAiService(LlmRouterService router) { this.router = router; }
    }

    @RestController
    static class AnnotatedAiController {
        @SuppressWarnings("unused")
        private final AnnotatedAiService service;
        AnnotatedAiController(AnnotatedAiService service) { this.service = service; }

        @PostMapping("/api/test/ask-annotated")
        @LlmResilience(value = LlmResilienceMode.GRACEFUL_FALLBACK,
                rationale = "annotated for the validator")
        public String ask() { return "ok"; }
    }

    @RestController
    static class NonAiController {
        @PostMapping("/api/test/non-ai")
        public String hello() { return "ok"; }
    }
}
