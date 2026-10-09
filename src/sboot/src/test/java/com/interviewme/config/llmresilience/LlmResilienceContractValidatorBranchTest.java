package com.interviewme.config.llmresilience;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.resilience.LlmResilience;
import com.interviewme.aichat.resilience.LlmResilienceMode;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import com.interviewme.aichat.springai.model.ChatModelRegistry;
import com.interviewme.config.LlmResilienceContractValidator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.stereotype.Service;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Spec 053 S-012 (C21) — the validator still sees LLM reachability on {@code impl/spring-ai}.
 *
 * <p>Unlike {@code LlmResilienceContractValidatorTest} (a stand-in class named
 * {@code LlmRouterService}), this test wires the REAL Spring AI facade bean and a service
 * that obtains a {@link ChatClient} from it, the way the framework-native callers on this
 * branch do. If the facade or the {@code ChatClient} path ever hid the dependency from the
 * bean factory, the unmarked endpoint would pass silently; the assertion that it IS flagged
 * makes a vacuous pass fail.
 */
@ExtendWith(OutputCaptureExtension.class)
class LlmResilienceContractValidatorBranchTest {

    @Test
    void unmarkedEndpoint_reachingTheSpringAiFacade_isFlagged(CapturedOutput output) {
        try (AnnotationConfigApplicationContext ctx = context(ChatClientAiService.class, UnmarkedController.class)) {
            assertThat(output.getOut())
                    .contains("LLM_RESILIENCE_MISSING")
                    .contains("UnmarkedController")
                    .contains("ask");

            LlmResilienceContractValidator strict = new LlmResilienceContractValidator();
            strict.setFailOnUnmarked(true);
            assertThatThrownBy(() -> strict.onApplicationEvent(new ContextRefreshedEvent(ctx)))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("UnmarkedController");
        }
    }

    @Test
    void annotatedEndpoint_isNotFlagged(CapturedOutput output) {
        try (AnnotationConfigApplicationContext ignored = context(ChatClientAiService.class, AnnotatedController.class)) {
            assertThat(output.getOut()).doesNotContain("LLM_RESILIENCE_MISSING");
            assertThat(output.getOut()).contains("llm_resilience_validator OK");
        }
    }

    private static AnnotationConfigApplicationContext context(Class<?>... beans) {
        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        AiProperties props = new AiProperties();
        ctx.registerBean(LlmRouterService.class, () -> new LlmRouterService(
                new ChatModelRegistry(List.of(), props), props, mock(LlmUsageTrackingService.class),
                event -> { }, 1, 10L));
        ctx.register(beans);
        ctx.register(LlmResilienceContractValidator.class);
        ctx.refresh();
        return ctx;
    }

    /** A framework-native caller: keeps the constructor dependency, talks ChatClient. */
    @Service
    static class ChatClientAiService {
        private final ChatClient chatClient;

        ChatClientAiService(LlmRouterService router) {
            this.chatClient = router.chatClient(null, null);
        }

        String ask() {
            return chatClient == null ? null : "unused";
        }
    }

    @RestController
    static class UnmarkedController {
        private final ChatClientAiService service;

        UnmarkedController(ChatClientAiService service) {
            this.service = service;
        }

        @PostMapping("/api/test/branch-ask")
        public String ask() {
            return service.ask();
        }
    }

    @RestController
    static class AnnotatedController {
        private final ChatClientAiService service;

        AnnotatedController(ChatClientAiService service) {
            this.service = service;
        }

        @PostMapping("/api/test/branch-ask-annotated")
        @LlmResilience(value = LlmResilienceMode.GRACEFUL_FALLBACK, rationale = "annotated for the validator")
        public String ask() {
            return service.ask();
        }
    }
}
