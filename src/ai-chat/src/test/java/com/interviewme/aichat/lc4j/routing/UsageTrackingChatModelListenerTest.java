package com.interviewme.aichat.lc4j.routing;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.anthropic.AnthropicTokenUsage;
import dev.langchain4j.model.chat.listener.ChatModelErrorContext;
import dev.langchain4j.model.chat.listener.ChatModelRequestContext;
import dev.langchain4j.model.chat.listener.ChatModelResponseContext;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/** Spec 053 L-013 — the usage listener: one row per response, main's token rules, nothing on error. */
class UsageTrackingChatModelListenerTest {

    // 400 + 400 chars → the chars/4 estimate is 200 prompt tokens
    private static final ChatRequest REQUEST = ChatRequest.builder()
            .messages(SystemMessage.from("s".repeat(400)), UserMessage.from("u".repeat(400)))
            .build();

    private final LlmUsageTrackingService tracking = mock(LlmUsageTrackingService.class);
    private final UsageTrackingChatModelListener listener = new UsageTrackingChatModelListener(tracking);

    private LlmResponse respond(LlmCallContext ctx, TokenUsage usage, ModelProvider provider) {
        Map<Object, Object> attributes = new HashMap<>();
        listener.onRequest(new ChatModelRequestContext(REQUEST, provider, attributes));
        ChatResponse response = ChatResponse.builder().aiMessage(AiMessage.from("answer")).tokenUsage(usage).build();
        listener.onResponse(new ChatModelResponseContext(response, REQUEST, provider, attributes));
        ArgumentCaptor<LlmResponse> captor = ArgumentCaptor.forClass(LlmResponse.class);
        verify(tracking).track(eq(ctx.tenantId()), eq(ctx.userId()), eq(ctx.source()), eq(ctx.servedProvider()),
                eq(ctx.servedModel()), eq(ctx.requestKind()), captor.capture(), anyLong());
        assertThat(ctx.response()).isSameAs(captor.getValue());
        return captor.getValue();
    }

    @Test
    void bogusClaudeProxyUsage_isNormalised() {
        try (var scope = LlmCallContext.open(1L, 10L, "PROFILE_CHAT", LlmSource.PLATFORM_PROXY, null)) {
            scope.context().beginAttempt("openai", "claude-sonnet", true, REQUEST);

            LlmResponse r = respond(scope.context(), new TokenUsage(2, 25, 27), ModelProvider.OPEN_AI);

            assertThat(r.inputTokens()).isEqualTo(200);
            assertThat(r.outputTokens()).isEqualTo(25);
            assertThat(r.totalTokens()).isEqualTo(225);
            assertThat(r.content()).isEqualTo("answer");
            assertThat(r.provider()).isEqualTo("openai");
            assertThat(r.model()).isEqualTo("claude-sonnet");
        }
    }

    @Test
    void nonOpenAiProviders_keepReportedFigures() {
        try (var scope = LlmCallContext.open(1L, null, "RERANK", LlmSource.PLATFORM_PROXY, "ollama")) {
            scope.context().beginAttempt("ollama", "qwen", false, REQUEST);

            LlmResponse r = respond(scope.context(), new TokenUsage(2, 25), ModelProvider.OLLAMA);

            assertThat(r.inputTokens()).isEqualTo(2);
            assertThat(r.outputTokens()).isEqualTo(25);
            assertThat(r.totalTokens()).isEqualTo(27);
        }
    }

    @Test
    void anthropicCacheTokensAreFoldedIntoInput() {
        try (var scope = LlmCallContext.open(1L, null, "X", LlmSource.PLATFORM_PROXY, "claude")) {
            scope.context().beginAttempt("claude", "claude-model", false, REQUEST);
            AnthropicTokenUsage usage = AnthropicTokenUsage.builder()
                    .inputTokenCount(100).outputTokenCount(20)
                    .cacheCreationInputTokens(30).cacheReadInputTokens(5)
                    .build();

            LlmResponse r = respond(scope.context(), usage, ModelProvider.ANTHROPIC);

            assertThat(r.inputTokens()).isEqualTo(135);
            assertThat(r.outputTokens()).isEqualTo(20);
            assertThat(r.totalTokens()).isEqualTo(155);
        }
    }

    @Test
    void byokSource_isNotNormalised_andTotalOnlyCountsAsCompletion() {
        try (var scope = LlmCallContext.open(1L, 10L, "JOB_FIT_CHAT", LlmSource.BYOK_USER, "openai")) {
            scope.context().beginAttempt("openai", "gpt-test", false, REQUEST);

            LlmResponse r = respond(scope.context(), new TokenUsage(null, null, 42), ModelProvider.OPEN_AI);

            assertThat(r.inputTokens()).isZero();
            assertThat(r.outputTokens()).isEqualTo(42);
            assertThat(r.totalTokens()).isEqualTo(42);
        }
    }

    @Test
    void withoutAnOpenContext_nothingIsTracked() {
        Map<Object, Object> attributes = new HashMap<>();
        listener.onRequest(new ChatModelRequestContext(REQUEST, ModelProvider.OPEN_AI, attributes));
        listener.onResponse(new ChatModelResponseContext(
                ChatResponse.builder().aiMessage(AiMessage.from("x")).build(), REQUEST, ModelProvider.OPEN_AI, attributes));

        verifyNoInteractions(tracking);
    }

    @Test
    void onError_tracksNothing() {
        try (var scope = LlmCallContext.open(1L, 10L, "X", LlmSource.PLATFORM_PROXY, null)) {
            Map<Object, Object> attributes = new HashMap<>();
            listener.onRequest(new ChatModelRequestContext(REQUEST, ModelProvider.OPEN_AI, attributes));
            listener.onError(new ChatModelErrorContext(new RuntimeException("boom"), REQUEST, ModelProvider.OPEN_AI, attributes));

            verify(tracking, never()).track(any(), any(), any(), any(), any(), any(), any(), anyLong());
            assertThat(scope.context().response()).isNull();
        }
    }
}
