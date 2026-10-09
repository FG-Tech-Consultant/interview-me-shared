package com.interviewme.config.llmresilience;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.lc4j.byok.ByokModelCache;
import com.interviewme.aichat.lc4j.model.ChatModelRegistryConfig;
import com.interviewme.aichat.lc4j.routing.UsageTrackingChatModelListener;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import com.interviewme.config.LlmResilienceContractValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Spec 053 L-012 (C21) — the resilience validator against THIS branch's real router facade.
 *
 * <p>{@code LlmResilienceContractValidatorTest} uses a local stand-in named
 * {@code LlmRouterService}; it would keep passing even if the branch renamed or re-typed the real
 * facade and the validator silently stopped seeing LLM controllers. Here the context holds the
 * real {@link LlmRouterService} (built by Spring from the LangChain4j wiring: registry config,
 * usage listener, BYOK cache) behind a controller → service chain, and the test requires the
 * validator to FLAG the unmarked endpoint — a vacuous pass fails.
 */
@ExtendWith(OutputCaptureExtension.class)
class LlmResilienceContractValidatorBranchTest {

    private static AnnotationConfigApplicationContext branchContext() {
        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        ctx.registerBean(AiProperties.class);
        ctx.registerBean(LlmUsageTrackingService.class, () -> mock(LlmUsageTrackingService.class));
        ctx.register(UsageTrackingChatModelListener.class, ChatModelRegistryConfig.class, ByokModelCache.class,
                LlmRouterService.class, UnmarkedBranchAiService.class, UnmarkedBranchAiController.class);
        return ctx;
    }

    @Test
    void realFacade_isRecognised_andTheUnmarkedEndpointIsFlagged(CapturedOutput output) {
        try (AnnotationConfigApplicationContext ctx = branchContext()) {
            ctx.register(LlmResilienceContractValidator.class);
            ctx.refresh();

            // the bean really is this branch's facade (no stand-in)
            assertThat(ctx.getBean(LlmRouterService.class).getClass()).isEqualTo(LlmRouterService.class);
            assertThat(output.getOut())
                    .contains("LLM_RESILIENCE_MISSING")
                    .contains("UnmarkedBranchAiController")
                    .contains("askBranch");
        }
    }

    @Test
    void failOnUnmarked_rejectsTheUnmarkedEndpoint() {
        try (AnnotationConfigApplicationContext ctx = branchContext()) {
            ctx.refresh();
            LlmResilienceContractValidator validator = new LlmResilienceContractValidator();
            validator.setFailOnUnmarked(true);

            assertThatThrownBy(() -> validator.onApplicationEvent(new ContextRefreshedEvent(ctx)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("UnmarkedBranchAiController");
        }
    }

    static class UnmarkedBranchAiService {
        @SuppressWarnings("unused")
        private final LlmRouterService router;

        UnmarkedBranchAiService(LlmRouterService router) {
            this.router = router;
        }
    }

    @RestController
    static class UnmarkedBranchAiController {
        @SuppressWarnings("unused")
        private final UnmarkedBranchAiService service;

        UnmarkedBranchAiController(UnmarkedBranchAiService service) {
            this.service = service;
        }

        @PostMapping("/api/test/ask-branch")
        public String askBranch() {
            return "ok";
        }
    }
}
