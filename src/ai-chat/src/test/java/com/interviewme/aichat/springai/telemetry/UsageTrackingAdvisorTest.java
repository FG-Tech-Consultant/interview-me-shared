package com.interviewme.aichat.springai.telemetry;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import com.interviewme.aichat.springai.fake.FakeChatModel;
import com.interviewme.aichat.springai.routing.LlmAdvisorContext;
import com.interviewme.aichat.springai.routing.RoutingChatModel;
import com.interviewme.aichat.testharness.FakeLlmBehavior;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.anthropic.api.AnthropicApi;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 053 S-013 — {@link UsageTrackingAdvisor}: one {@code track(..)} per successful call,
 * attribution from the advisor context, proxy-usage normalisation only where main applied
 * it (platform OpenAI-protocol providers), verbatim otherwise (fake, Anthropic with
 * prompt-cache tokens folded in).
 */
class UsageTrackingAdvisorTest {

    /** 400 + 400 chars → the chars/4 estimate is 200 prompt tokens. */
    private static final Prompt PROMPT = new Prompt(List.of(new SystemMessage("s".repeat(400)),
            new UserMessage("u".repeat(400))));

    private final LlmUsageTrackingService tracking = mock(LlmUsageTrackingService.class);
    private final UsageTrackingAdvisor advisor = new UsageTrackingAdvisor(tracking);

    @Test
    void bogusProxyUsage_isNormalised_andTrackedOnceWithAttribution() {
        ChatResponse raw = response("ok", new DefaultUsage(2, 25, 27));
        ChatClientResponse out = advise(RoutingChatModel.stamp(raw, "openai", "claude-sonnet-5", true),
                LlmAdvisorContext.params(1L, 10L, "PROFILE_CHAT", LlmSource.PLATFORM_PROXY));

        ArgumentCaptor<LlmResponse> tracked = ArgumentCaptor.forClass(LlmResponse.class);
        verify(tracking, times(1)).track(eq(1L), eq(10L), eq(LlmSource.PLATFORM_PROXY), eq("openai"),
                eq("claude-sonnet-5"), eq("PROFILE_CHAT"), tracked.capture(), anyLong());
        assertThat(tracked.getValue().inputTokens()).isEqualTo(200);
        assertThat(tracked.getValue().outputTokens()).isEqualTo(25);
        assertThat(tracked.getValue().totalTokens()).isEqualTo(225);
        assertThat(tracked.getValue().content()).isEqualTo("ok");
        assertThat(out.context().get(LlmAdvisorContext.LLM_RESPONSE)).isSameAs(tracked.getValue());
    }

    @Test
    void plausibleUsage_isKeptVerbatim() {
        advise(RoutingChatModel.stamp(response("ok", new DefaultUsage(190, 25, 215)), "openai", "m", true),
                LlmAdvisorContext.params(1L, null, "X", null));

        ArgumentCaptor<LlmResponse> tracked = ArgumentCaptor.forClass(LlmResponse.class);
        verify(tracking).track(any(), any(), any(), any(), any(), any(), tracked.capture(), anyLong());
        assertThat(tracked.getValue().inputTokens()).isEqualTo(190);
        assertThat(tracked.getValue().totalTokens()).isEqualTo(215);
    }

    @Test
    void missingUsage_onProxy_estimatesThePromptSide() {
        advise(RoutingChatModel.stamp(response("ok", new EmptyUsage()), "openai", "m", true),
                LlmAdvisorContext.params(1L, null, "X", null));

        ArgumentCaptor<LlmResponse> tracked = ArgumentCaptor.forClass(LlmResponse.class);
        verify(tracking).track(any(), any(), any(), any(), any(), any(), tracked.capture(), anyLong());
        assertThat(tracked.getValue().inputTokens()).isEqualTo(200);
        assertThat(tracked.getValue().outputTokens()).isZero();
        assertThat(tracked.getValue().totalTokens()).isEqualTo(200);
    }

    @Test
    void nonOpenAiProvider_isNotNormalised_andAnthropicCacheTokensCountAsInput() {
        Usage anthropic = new DefaultUsage(2, 30, 32, new AnthropicApi.Usage(2, 30, 100, 50));
        advise(RoutingChatModel.stamp(response("ok", anthropic), "claude", "claude-test", false),
                LlmAdvisorContext.params(1L, null, "X", null));

        ArgumentCaptor<LlmResponse> tracked = ArgumentCaptor.forClass(LlmResponse.class);
        verify(tracking).track(any(), any(), any(), eq("claude"), eq("claude-test"), any(), tracked.capture(), anyLong());
        assertThat(tracked.getValue().inputTokens()).isEqualTo(152);
        assertThat(tracked.getValue().outputTokens()).isEqualTo(30);
        assertThat(tracked.getValue().totalTokens()).isEqualTo(182);
    }

    @Test
    void fakeResponses_areTrackedVerbatim() {
        advise(FakeChatModel.synthesize(FakeLlmBehavior.OK, 0, "openai", "gpt-test"),
                LlmAdvisorContext.params(42L, null, null, null));

        ArgumentCaptor<LlmResponse> tracked = ArgumentCaptor.forClass(LlmResponse.class);
        verify(tracking).track(eq(42L), eq(null), eq(LlmSource.PLATFORM_PROXY), eq("openai"), eq("gpt-test"),
                eq("UNSPECIFIED"), tracked.capture(), anyLong());
        assertThat(tracked.getValue().inputTokens()).isEqualTo(42);
        assertThat(tracked.getValue().outputTokens()).isEqualTo(10);
        assertThat(tracked.getValue().totalTokens()).isEqualTo(52);
    }

    @Test
    void noAdvisorParams_defaultsToUnspecifiedPlatformCall() {
        advise(RoutingChatModel.stamp(response("ok", new DefaultUsage(190, 25, 215)), "openai", "m", true), Map.of());

        verify(tracking).track(eq(null), eq(null), eq(LlmSource.PLATFORM_PROXY), eq("openai"), eq("m"),
                eq("UNSPECIFIED"), any(), anyLong());
    }

    @Test
    void failedCall_tracksNothing() {
        CallAdvisorChain chain = mock(CallAdvisorChain.class);
        when(chain.nextCall(any())).thenThrow(new IllegalStateException("provider down"));

        assertThatThrownBy(() -> advisor.adviseCall(new ChatClientRequest(PROMPT, Map.of()), chain))
                .isInstanceOf(IllegalStateException.class);
        verify(tracking, never()).track(any(), any(), any(), any(), any(), any(), any(), anyLong());
    }

    @Test
    void isOutermost() {
        assertThat(advisor.getOrder()).isLessThan(new com.interviewme.aichat.springai.fake.FakeLlmAdvisor(null).getOrder());
    }

    private ChatClientResponse advise(ChatResponse response, Map<String, Object> ctx) {
        CallAdvisorChain chain = mock(CallAdvisorChain.class);
        ChatClientRequest request = new ChatClientRequest(PROMPT, ctx);
        when(chain.nextCall(any())).thenReturn(ChatClientResponse.builder().chatResponse(response)
                .context(request.context()).build());
        return advisor.adviseCall(request, chain);
    }

    private static ChatResponse response(String text, Usage usage) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))),
                ChatResponseMetadata.builder().usage(usage).build());
    }
}
