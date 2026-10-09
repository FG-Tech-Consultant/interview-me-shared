package com.interviewme.aichat.lc4j.fake;

import com.interviewme.aichat.lc4j.routing.Lc4jErrorClassifier;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.aichat.testharness.FakeLlmBehavior;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spec 053 L-013 — port of main's {@code FakeLlmClientTest}: the five canonical behaviours of the
 * chaos harness, now synthesized by {@link FakeChatModel}. Cleared after each test (R2).
 */
class FakeChatModelTest {

    private final FakeChatModel model = new FakeChatModel(List.of());

    @AfterEach
    void clearHolder() {
        FakeLlmHolder.clear();
    }

    @Test
    void okBehavior_returnsCannedDeterministicResponse() {
        FakeLlmHolder.set(FakeLlmBehavior.OK);

        ChatResponse response = model.chat(dev.langchain4j.model.chat.request.ChatRequest.builder()
                .messages(dev.langchain4j.data.message.UserMessage.from("hello")).build());

        assertThat(response.aiMessage().text()).isEqualTo(FakeChatModel.OK_CONTENT);
        assertThat(response.tokenUsage().inputTokenCount()).isEqualTo(42);
        assertThat(response.tokenUsage().outputTokenCount()).isEqualTo(10);
        assertThat(response.tokenUsage().totalTokenCount()).isEqualTo(52);
        assertThat(response.modelName()).isEqualTo(FakeChatModel.MODEL);
    }

    @Test
    void unavailableBehavior_throwsConnectionRefusedRuntimeException_classifiedLikeMain() {
        FakeLlmHolder.set(FakeLlmBehavior.UNAVAILABLE);

        assertThatThrownBy(() -> model.chat("hello"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("connection refused")
                .hasMessageContaining("fake")
                .satisfies(e -> assertThat(Lc4jErrorClassifier.classify(e)).isEqualTo(LlmErrorCategory.UNKNOWN));
    }

    @Test
    void garbageBehavior_returnsValidJsonWithWrongShape() {
        FakeLlmHolder.set(FakeLlmBehavior.GARBAGE);

        ChatResponse response = FakeChatModel.synthesize(FakeLlmBehavior.GARBAGE, 0L, "m");

        assertThat(response.aiMessage().text()).isEqualTo(FakeChatModel.GARBAGE_CONTENT);
        assertThat(response.aiMessage().text()).startsWith("{").endsWith("}").contains("unexpected_key");
        assertThat(response.tokenUsage().totalTokenCount()).isEqualTo(100);
        assertThat(model.chat("hello")).isNotNull();
    }

    @Test
    void slowBehavior_blocksAtLeastConfiguredDelayThenReturnsOk() {
        long requested = 200L;
        FakeLlmHolder.set(FakeLlmBehavior.SLOW, requested);

        long start = System.currentTimeMillis();
        String answer = model.chat("hello");
        long elapsed = System.currentTimeMillis() - start;

        assertThat(answer).isEqualTo(FakeChatModel.OK_CONTENT);
        assertThat(elapsed).isGreaterThanOrEqualTo(requested - 50L);
        assertThat(elapsed).isLessThan(requested + 2000L);
    }

    @Test
    void timeoutBehavior_constantAboveTheProxyTimeout_andOkSynthesisKeepsTheModel() {
        // The TIMEOUT branch sleeps ~30 s, too long for a unit test: assert the constant instead.
        assertThat(FakeChatModel.DEFAULT_TIMEOUT_SLEEP_MS).isGreaterThanOrEqualTo(30_000L);

        ChatResponse response = FakeChatModel.synthesize(FakeLlmBehavior.OK, 0L, "gpt-4o-mini");
        assertThat(response.modelName()).isEqualTo("gpt-4o-mini");
        assertThat(response.aiMessage().text()).isEqualTo(FakeChatModel.OK_CONTENT);
    }

    @Test
    void emptyHolder_defaultsToOk() {
        FakeLlmHolder.clear();

        assertThat(model.chat("hello")).isEqualTo(FakeChatModel.OK_CONTENT);
    }

    @Test
    void requestedModelNameIsEchoed() {
        ChatResponse response = model.chat(dev.langchain4j.model.chat.request.ChatRequest.builder()
                .messages(dev.langchain4j.data.message.UserMessage.from("hello")).modelName("m-x").build());

        assertThat(response.modelName()).isEqualTo("m-x");
    }
}
