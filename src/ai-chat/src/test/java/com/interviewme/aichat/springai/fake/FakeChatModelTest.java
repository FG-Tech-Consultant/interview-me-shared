package com.interviewme.aichat.springai.fake;

import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.aichat.resilience.LlmErrorClassifier;
import com.interviewme.aichat.springai.routing.LlmAdvisorContext;
import com.interviewme.aichat.testharness.FakeLlmBehavior;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spec 053 S-013 — port of main's {@code FakeLlmClientTest}: the five canonical
 * {@link FakeLlmBehavior}s synthesized by {@link FakeChatModel}, with the same content,
 * token counts and exceptions (and therefore the same error categories).
 */
class FakeChatModelTest {

    private static final Prompt DUMMY = new Prompt("system prompt");

    @AfterEach
    void clearHolder() {
        FakeLlmHolder.clear();
    }

    @Test
    void okBehavior_returnsCannedDeterministicResponse() {
        FakeLlmHolder.set(FakeLlmBehavior.OK);

        ChatResponse response = FakeChatModel.INSTANCE.call(DUMMY);

        assertThat(response.getResult().getOutput().getText()).isEqualTo(FakeChatModel.OK_CONTENT);
        assertThat(response.getMetadata().getUsage().getPromptTokens()).isEqualTo(42);
        assertThat(response.getMetadata().getUsage().getCompletionTokens()).isEqualTo(10);
        assertThat(response.getMetadata().getUsage().getTotalTokens()).isEqualTo(52);
        assertThat((String) response.getMetadata().get(LlmAdvisorContext.META_PROVIDER)).isEqualTo("fake");
        assertThat((String) response.getMetadata().get(LlmAdvisorContext.META_MODEL)).isEqualTo("fake-model-v1");
        assertThat((Boolean) response.getMetadata().get(LlmAdvisorContext.META_NORMALISE_USAGE)).isFalse();
    }

    @Test
    void unavailableBehavior_throwsConnectionRefusedRuntimeException_classifiedAsMainDid() {
        FakeLlmHolder.set(FakeLlmBehavior.UNAVAILABLE);

        assertThatThrownBy(() -> FakeChatModel.INSTANCE.call(DUMMY))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("connection refused")
                .hasMessageContaining("fake")
                .satisfies(e -> assertThat(LlmErrorClassifier.classify(e)).isEqualTo(LlmErrorCategory.UNKNOWN));
    }

    @Test
    void garbageBehavior_returnsValidJsonWithWrongShape() {
        FakeLlmHolder.set(FakeLlmBehavior.GARBAGE);

        ChatResponse response = FakeChatModel.INSTANCE.call(DUMMY);

        String text = response.getResult().getOutput().getText();
        assertThat(text).isEqualTo(FakeChatModel.GARBAGE_CONTENT);
        assertThat(text).startsWith("{").endsWith("}").contains("unexpected_key");
        assertThat(response.getMetadata().getUsage().getTotalTokens()).isEqualTo(100);
    }

    @Test
    void slowBehavior_blocksAtLeastConfiguredDelayThenReturnsOk() {
        long requested = 200L;
        FakeLlmHolder.set(FakeLlmBehavior.SLOW, requested);

        long start = System.currentTimeMillis();
        ChatResponse response = FakeChatModel.INSTANCE.call(DUMMY);
        long elapsed = System.currentTimeMillis() - start;

        assertThat(response.getResult().getOutput().getText()).isEqualTo(FakeChatModel.OK_CONTENT);
        assertThat(elapsed).isGreaterThanOrEqualTo(requested - 50L);
        assertThat(elapsed).isLessThan(requested + 2000L);
    }

    @Test
    void slowBehavior_smallSlowMsIsHonoured() {
        FakeLlmHolder.set(FakeLlmBehavior.SLOW, 100L);

        long start = System.currentTimeMillis();
        FakeChatModel.INSTANCE.call(DUMMY);

        assertThat(System.currentTimeMillis() - start).isGreaterThanOrEqualTo(100L);
    }

    @Test
    void timeoutBehavior_constantAndSynthesizeLabels() {
        assertThat(FakeChatModel.DEFAULT_TIMEOUT_SLEEP_MS).isGreaterThanOrEqualTo(30_000L);

        ChatResponse response = FakeChatModel.synthesize(FakeLlmBehavior.OK, 0L, "openai", "gpt-4o-mini");
        assertThat((String) response.getMetadata().get(LlmAdvisorContext.META_PROVIDER)).isEqualTo("openai");
        assertThat((String) response.getMetadata().get(LlmAdvisorContext.META_MODEL)).isEqualTo("gpt-4o-mini");
        assertThat(response.getResult().getOutput().getText()).isEqualTo(FakeChatModel.OK_CONTENT);
    }

    @Test
    void emptyHolder_defaultsToOk() {
        FakeLlmHolder.clear();

        ChatResponse response = FakeChatModel.INSTANCE.call(DUMMY);

        assertThat(response.getResult().getOutput().getText()).isEqualTo(FakeChatModel.OK_CONTENT);
    }

    @Test
    void provider_andModel_areStableConstants() {
        assertThat(FakeChatModel.PROVIDER).isEqualTo("fake");
        assertThat(FakeChatModel.MODEL).isEqualTo("fake-model-v1");
        assertThat(FakeChatModel.INSTANCE.getDefaultOptions().getModel()).isEqualTo("fake-model-v1");
    }
}
