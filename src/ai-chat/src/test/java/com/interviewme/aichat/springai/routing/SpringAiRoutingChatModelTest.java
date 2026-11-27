package com.interviewme.aichat.springai.routing;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.event.LlmProviderFailureEvent;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import com.interviewme.aichat.springai.fake.FakeChatModel;
import com.interviewme.aichat.springai.model.ChatModelRegistry;
import com.interviewme.aichat.springai.model.ProviderChatModel;
import com.interviewme.aichat.springai.model.ProviderInfo;
import com.interviewme.aichat.springai.model.ProviderKind;
import com.interviewme.aichat.testharness.FakeLlmBehavior;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.retry.NonTransientAiException;
import org.springframework.ai.retry.TransientAiException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.web.client.ResourceAccessException;

import java.net.SocketTimeoutException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 053 S-013 — port of main's {@code LlmRouterServiceRoutingTest} (Spec 048) and
 * {@code LlmRouterServiceFakeDecoratorTest} (Spec 037) onto {@link RoutingChatModel} and the
 * routed {@code ChatClient} behind the {@link LlmRouterService} facade. Same cases: gate
 * timeout, weighted round-robin, single-pass failover, override with no failover, and the
 * fake short-circuit with usage tracking and event suppression. Providers are Mockito
 * {@link ChatModel}s throwing real Spring AI exceptions.
 */
class SpringAiRoutingChatModelTest {

    private ChatModel primary;
    private ChatModel secondary;
    private LlmUsageTrackingService usageTrackingService;
    private ApplicationEventPublisher events;
    private AiProperties aiProperties;

    @BeforeEach
    void setUp() {
        primary = mock(ChatModel.class);
        secondary = mock(ChatModel.class);
        usageTrackingService = mock(LlmUsageTrackingService.class);
        events = mock(ApplicationEventPublisher.class);

        aiProperties = new AiProperties();
        aiProperties.setDefaultProvider("primary");
        aiProperties.getRouting().setEnabled(true);
        aiProperties.getRouting().setProviders(List.of("primary", "secondary"));
        aiProperties.getRouting().setFailoverEnabled(true);
    }

    @AfterEach
    void clearHolder() {
        FakeLlmHolder.clear();
    }

    private LlmRouterService router() {
        return router(8, 1000L);
    }

    private LlmRouterService router(int maxConcurrent, long gateTimeoutMs) {
        ChatModelRegistry registry = new ChatModelRegistry(List.of(
                new ProviderChatModel(new ProviderInfo("primary", "http://primary.test/v1", "m1",
                        ProviderKind.OPENAI_COMPATIBLE), primary),
                new ProviderChatModel(new ProviderInfo("secondary", "http://secondary.test/v1", "m2",
                        ProviderKind.OPENAI_COMPATIBLE), secondary)), aiProperties);
        return new LlmRouterService(registry, aiProperties, usageTrackingService, events, maxConcurrent, gateTimeoutMs);
    }

    private static ChatResponse ok(String content) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(content))),
                ChatResponseMetadata.builder().usage(new DefaultUsage(10, 5, 15)).build());
    }

    private static List<LlmChatMessage> q(String text) {
        return List.of(new LlmChatMessage("user", text));
    }

    // ── routing (Spec 048) ───────────────────────────────────────────────────

    @Test
    void primaryHealthy_neverTouchesSecondary() {
        when(primary.call(any(Prompt.class))).thenReturn(ok("ok"));

        LlmCompletionResult result = router().completeWithRequest(1L, "sys", q("q"));

        assertThat(result.response().content()).isEqualTo("ok");
        assertThat(result.response().provider()).isEqualTo("primary");
        assertThat(result.response().model()).isEqualTo("m1");
        verify(secondary, never()).call(any(Prompt.class));
        verify(events, never()).publishEvent(any());
    }

    @Test
    void primaryFails_failsOverToSecondary_andPublishesFailureEvent() {
        when(primary.call(any(Prompt.class))).thenThrow(new TransientAiException("500 - boom"));
        when(secondary.call(any(Prompt.class))).thenReturn(ok("ok"));

        LlmCompletionResult result = router().completeWithRequest(1L, "sys", q("q"));

        assertThat(result.response().content()).isEqualTo("ok");
        assertThat(result.response().provider()).isEqualTo("secondary");
        verify(primary, times(1)).call(any(Prompt.class));
        verify(secondary, times(1)).call(any(Prompt.class));

        ArgumentCaptor<LlmProviderFailureEvent> captor = ArgumentCaptor.forClass(LlmProviderFailureEvent.class);
        verify(events, times(1)).publishEvent(captor.capture());
        assertThat(captor.getValue().provider()).isEqualTo("primary");
        assertThat(captor.getValue().category()).isEqualTo(LlmErrorCategory.SERVER);
        assertThat(captor.getValue().terminal()).isFalse();
        // Usage is recorded once, against the provider that actually served the call.
        verify(usageTrackingService, times(1)).track(eq(1L), any(), eq(LlmSource.PLATFORM_PROXY),
                eq("secondary"), eq("m2"), anyString(), any(), anyLong());
    }

    @Test
    void bothFail_eachTriedExactlyOnce_noLoop_throwsFriendlyError() {
        when(primary.call(any(Prompt.class))).thenThrow(new NonTransientAiException("429 - quota"));
        when(secondary.call(any(Prompt.class))).thenThrow(
                new ResourceAccessException("connect timed out", new SocketTimeoutException("connect timed out")));

        assertThatThrownBy(() -> router().completeWithRequest(1L, "sys", q("q")))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessage("AI service temporarily unavailable");

        verify(primary, times(1)).call(any(Prompt.class));
        verify(secondary, times(1)).call(any(Prompt.class));

        ArgumentCaptor<LlmProviderFailureEvent> captor = ArgumentCaptor.forClass(LlmProviderFailureEvent.class);
        verify(events, times(2)).publishEvent(captor.capture());
        List<LlmProviderFailureEvent> published = captor.getAllValues();
        assertThat(published.get(0).category()).isEqualTo(LlmErrorCategory.RATE_LIMIT_QUOTA);
        assertThat(published.get(0).terminal()).isFalse();
        assertThat(published.get(1).category()).isEqualTo(LlmErrorCategory.TIMEOUT);
        assertThat(published.get(1).terminal()).isTrue();
        verify(usageTrackingService, never()).track(any(), any(), any(), any(), any(), any(), any(), anyLong());
    }

    @Test
    void errorAsContent_isTreatedAsFailure_failsOverAndNeverReachesCaller() {
        // main v1.93.1 — claude-proxy relays a failed CLI run as HTTP 200 content.
        when(primary.call(any(Prompt.class))).thenReturn(
                ok("API Error: Sonnet 5.5's safeguards flagged this message. Request ID: req_x"));
        when(secondary.call(any(Prompt.class))).thenReturn(ok("ok"));

        LlmCompletionResult result = router().completeWithRequest(1L, "sys", q("q"));

        assertThat(result.response().content()).isEqualTo("ok");
        ArgumentCaptor<LlmProviderFailureEvent> captor = ArgumentCaptor.forClass(LlmProviderFailureEvent.class);
        verify(events, times(1)).publishEvent(captor.capture());
        assertThat(captor.getValue().category()).isEqualTo(LlmErrorCategory.ERROR_IN_BODY);
    }

    @Test
    void errorAsContent_withoutFailover_throwsFriendlyError() {
        aiProperties.getRouting().setFailoverEnabled(false);
        when(primary.call(any(Prompt.class))).thenReturn(ok("API Error: 500 internal"));

        assertThatThrownBy(() -> router().completeWithRequest(1L, "sys", q("q")))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessage("AI service temporarily unavailable");
        verify(usageTrackingService, never()).track(any(), any(), any(), any(), any(), any(), any(), anyLong());
    }

    @Test
    void reverseDirection_secondaryFirstWhenConfigured_failsBackToPrimary() {
        aiProperties.getRouting().setProviders(List.of("secondary", "primary"));
        when(secondary.call(any(Prompt.class))).thenThrow(new TransientAiException("502 - down"));
        when(primary.call(any(Prompt.class))).thenReturn(ok("ok"));

        LlmCompletionResult result = router().completeWithRequest(1L, "sys", q("q"));

        assertThat(result.response().content()).isEqualTo("ok");
        verify(secondary, times(1)).call(any(Prompt.class));
        verify(primary, times(1)).call(any(Prompt.class));
    }

    @Test
    void failoverDisabled_singleAttemptOnly() {
        aiProperties.getRouting().setFailoverEnabled(false);
        when(primary.call(any(Prompt.class))).thenThrow(new TransientAiException("500 - boom"));

        assertThatThrownBy(() -> router().completeWithRequest(1L, "sys", q("q")))
                .isInstanceOf(LlmUnavailableException.class);

        verify(primary, times(1)).call(any(Prompt.class));
        verify(secondary, never()).call(any(Prompt.class));
    }

    @Test
    void routingDisabled_usesDefaultProviderOnly() {
        aiProperties.getRouting().setEnabled(false);
        when(primary.call(any(Prompt.class))).thenThrow(new TransientAiException("500 - boom"));

        assertThatThrownBy(() -> router().completeWithRequest(1L, "sys", q("q")))
                .isInstanceOf(LlmUnavailableException.class);

        verify(primary, times(1)).call(any(Prompt.class));
        verify(secondary, never()).call(any(Prompt.class));
    }

    @Test
    void providerOverride_neverFailsOver() {
        when(secondary.call(any(Prompt.class))).thenThrow(new TransientAiException("500 - boom"));

        assertThatThrownBy(() -> router().completeWithRequest(1L, "secondary", null, "sys", q("q")))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessage("AI service temporarily unavailable");

        verify(secondary, times(1)).call(any(Prompt.class));
        verify(primary, never()).call(any(Prompt.class));
        ArgumentCaptor<LlmProviderFailureEvent> captor = ArgumentCaptor.forClass(LlmProviderFailureEvent.class);
        verify(events, times(1)).publishEvent(captor.capture());
        assertThat(captor.getValue().provider()).isEqualTo("secondary");
        assertThat(captor.getValue().terminal()).isTrue();
    }

    @Test
    void unknownProviderOverride_fallsBackToDefaultProvider() {
        when(primary.call(any(Prompt.class))).thenReturn(ok("ok"));

        LlmCompletionResult result = router().completeWithRequest(1L, "ghost", null, "sys", q("q"));

        assertThat(result.response().provider()).isEqualTo("primary");
        verify(primary, times(1)).call(any(Prompt.class));
    }

    @Test
    void loadBalancing_weightedSplitDistributesAcrossProviders() {
        aiProperties.getRouting().setLoadBalancingEnabled(true);
        aiProperties.getRouting().setWeights(List.of(3, 1));
        when(primary.call(any(Prompt.class))).thenReturn(ok("ok"));
        when(secondary.call(any(Prompt.class))).thenReturn(ok("ok2"));

        LlmRouterService router = router();
        for (int i = 0; i < 8; i++) {
            router.completeWithRequest(1L, "sys", q("q" + i));
        }

        // Weights 3:1 over 8 ticks → 6 primary, 2 secondary.
        verify(primary, times(6)).call(any(Prompt.class));
        verify(secondary, times(2)).call(any(Prompt.class));
    }

    @Test
    void unknownCandidatesAreSkipped_fallsBackToDefault() {
        aiProperties.getRouting().setProviders(List.of("ghost", "phantom"));
        when(primary.call(any(Prompt.class))).thenReturn(ok("ok"));

        LlmCompletionResult result = router().completeWithRequest(1L, "sys", q("q"));

        assertThat(result.response().content()).isEqualTo("ok");
        verify(primary, times(1)).call(any(Prompt.class));
    }

    @Test
    void responseWithoutGeneration_isAProviderFailure_andFailsOver() {
        when(primary.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of()));
        when(secondary.call(any(Prompt.class))).thenReturn(ok("ok"));

        LlmCompletionResult result = router().completeWithRequest(1L, "sys", q("q"));

        assertThat(result.response().content()).isEqualTo("ok");
        ArgumentCaptor<LlmProviderFailureEvent> captor = ArgumentCaptor.forClass(LlmProviderFailureEvent.class);
        verify(events).publishEvent(captor.capture());
        assertThat(captor.getValue().category()).isEqualTo(LlmErrorCategory.UNKNOWN);
    }

    @Test
    void requestSent_isTheAuditedLlmRequest_andModelOverrideReachesTheProvider() {
        when(primary.call(any(Prompt.class))).thenReturn(ok("ok"));

        LlmCompletionResult result = router().completeWithRequestAudited(1L, 9L, "PROFILE_CHAT", null, "m1-big",
                "sys", q("hello"));

        LlmRequest sent = result.request();
        assertThat(sent.systemPrompt()).isEqualTo("sys");
        assertThat(sent.messages()).containsExactly(new LlmChatMessage("user", "hello"));
        assertThat(sent.requestKind()).isEqualTo("PROFILE_CHAT");
        assertThat(sent.userId()).isEqualTo(9L);
        assertThat(sent.tenantId()).isEqualTo(1L);
        assertThat(sent.modelOverride()).isEqualTo("m1-big");
        assertThat(result.response().model()).isEqualTo("m1-big");

        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(primary).call(prompt.capture());
        assertThat(prompt.getValue().getOptions().getModel()).isEqualTo("m1-big");
        assertThat(prompt.getValue().getInstructions()).hasSize(2);
        assertThat(prompt.getValue().getInstructions().get(0).getText()).isEqualTo("sys");
    }

    // ── gate ─────────────────────────────────────────────────────────────────

    @Test
    void gateTimeout_isTerminal_noFailover_noEvent() throws Exception {
        CountDownLatch inside = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(primary.call(any(Prompt.class))).thenAnswer(inv -> {
            inside.countDown();
            release.await(5, TimeUnit.SECONDS);
            return ok("slow");
        });
        LlmRouterService router = router(1, 100L);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<LlmCompletionResult> holder = pool.submit(() -> router.completeWithRequest(1L, "sys", q("a")));
            assertThat(inside.await(5, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> router.completeWithRequest(1L, "sys", q("b")))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessage("AI service is at capacity, please retry shortly");

            release.countDown();
            assertThat(holder.get(5, TimeUnit.SECONDS).response().content()).isEqualTo("slow");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        verify(secondary, never()).call(any(Prompt.class));
        verify(events, never()).publishEvent(any());
    }

    // ── fake harness (Spec 037) ──────────────────────────────────────────────

    @Test
    void fakeOk_shortCircuits_stillTracksUsage_withRealProviderAndModel() {
        aiProperties.getRouting().setEnabled(false);
        FakeLlmHolder.set(FakeLlmBehavior.OK);

        LlmCompletionResult result = router().completeWithRequest(42L, "system prompt", q("hello"));

        assertThat(result.response().content()).isEqualTo(FakeChatModel.OK_CONTENT);
        assertThat(result.response().provider()).isEqualTo("primary");
        assertThat(result.response().model()).isEqualTo("m1");
        assertThat(result.response().inputTokens()).isEqualTo(42);
        assertThat(result.response().outputTokens()).isEqualTo(10);
        assertThat(result.response().totalTokens()).isEqualTo(52);
        assertThat(result.request().tenantId()).isEqualTo(42L);
        verify(primary, never()).call(any(Prompt.class));
        // v1.61.1 regression catch (T-023): the synthetic success is tracked like a real one.
        verify(usageTrackingService, times(1)).track(eq(42L), any(), eq(LlmSource.PLATFORM_PROXY),
                eq("primary"), eq("m1"), anyString(), any(), anyLong());
    }

    @Test
    void fakeUnavailable_throwsLlmUnavailable_noUsage_noEvent() {
        FakeLlmHolder.set(FakeLlmBehavior.UNAVAILABLE);

        assertThatThrownBy(() -> router().completeWithRequest(42L, "system prompt", q("hi")))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessage("AI service temporarily unavailable");

        verify(primary, never()).call(any(Prompt.class));
        verify(secondary, never()).call(any(Prompt.class));
        verify(usageTrackingService, never()).track(any(), any(), any(), any(), any(), any(), any(), anyLong());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void fakeGarbage_returnsBadJson_andStillTracksUsage() {
        FakeLlmHolder.set(FakeLlmBehavior.GARBAGE);

        LlmCompletionResult result = router().completeWithRequest(42L, "system prompt", q("hi"));

        assertThat(result.response().content()).contains("unexpected_key");
        verify(primary, never()).call(any(Prompt.class));
        verify(usageTrackingService, times(1)).track(any(), any(), any(),
                anyString(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void emptyHolder_callsRealModel_andTracksUsage() {
        FakeLlmHolder.clear();
        when(primary.call(any(Prompt.class))).thenReturn(ok("real-content"));

        LlmCompletionResult result = router().completeWithRequest(42L, "sys", q("hi"));

        assertThat(result.response().content()).isEqualTo("real-content");
        verify(primary, times(1)).call(any(Prompt.class));
        verify(usageTrackingService, times(1)).track(any(), any(), any(),
                anyString(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void realProviderFailure_whileFakeHolderActiveOnAnotherPath_isNotPublished() {
        // A provider failure while the chaos harness is active is synthetic by definition:
        // calling the routing model directly (no advisor) with the holder set must not page.
        FakeLlmHolder.set(FakeLlmBehavior.OK);
        when(primary.call(any(Prompt.class))).thenThrow(new TransientAiException("500 - boom"));
        aiProperties.getRouting().setEnabled(false);
        ChatModelRegistry registry = new ChatModelRegistry(List.of(new ProviderChatModel(
                new ProviderInfo("primary", "http://primary.test/v1", "m1", ProviderKind.OPENAI_COMPATIBLE), primary)),
                aiProperties);
        RoutingChatModel routing = new RoutingChatModel(registry, aiProperties, events, 8, 1000L);

        assertThatThrownBy(() -> routing.call(new Prompt("hi"))).isInstanceOf(LlmUnavailableException.class);
        verify(events, never()).publishEvent(any());
    }
}
