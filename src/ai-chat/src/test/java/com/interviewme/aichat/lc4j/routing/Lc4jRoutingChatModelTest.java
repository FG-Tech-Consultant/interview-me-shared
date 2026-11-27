package com.interviewme.aichat.lc4j.routing;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.event.LlmProviderFailureEvent;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.lc4j.byok.ByokModelCache;
import com.interviewme.aichat.lc4j.fake.FakeChatModel;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry.Provider;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry.ProviderInfo;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import com.interviewme.aichat.testharness.FakeLlmBehavior;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import dev.langchain4j.exception.HttpException;
import dev.langchain4j.exception.InternalServerException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.exception.TimeoutException;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.chat.response.ChatResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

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

/**
 * Spec 053 L-013 — port of main's {@code LlmRouterServiceRoutingTest} (Spec 048: weighted load
 * balancing, single-pass failover, override without failover, error classification, failure
 * events) and {@code LlmRouterServiceFakeDecoratorTest} (Spec 037: fake short-circuit, usage still
 * tracked, events suppressed), plus the concurrency-gate timeout — now against
 * {@link RoutingChatModel} with LangChain4j provider models (scripted) and the usage listener.
 */
class Lc4jRoutingChatModelTest {

    private static final List<LlmChatMessage> HISTORY = List.of(new LlmChatMessage("user", "q"));

    private LlmUsageTrackingService tracking;
    private ApplicationEventPublisher events;
    private UsageTrackingChatModelListener listener;
    private AiProperties ai;
    private ScriptedChatModel primary;
    private ScriptedChatModel secondary;

    @BeforeEach
    void setUp() {
        tracking = mock(LlmUsageTrackingService.class);
        events = mock(ApplicationEventPublisher.class);
        listener = new UsageTrackingChatModelListener(tracking);
        List<ChatModelListener> listeners = List.of(listener);
        primary = new ScriptedChatModel(ModelProvider.OTHER, listeners);
        secondary = new ScriptedChatModel(ModelProvider.OTHER, listeners);

        ai = new AiProperties();
        ai.setDefaultProvider("primary");
        ai.getRouting().setEnabled(true);
        ai.getRouting().setProviders(List.of("primary", "secondary"));
        ai.getRouting().setFailoverEnabled(true);
    }

    @AfterEach
    void clearHolder() {
        FakeLlmHolder.clear();
    }

    private ChatModelRegistry registry() {
        return new ChatModelRegistry(List.of(
                new Provider(new ProviderInfo("primary", "http://primary.invalid/v1", "m1"), primary),
                new Provider(new ProviderInfo("secondary", "http://secondary.invalid/v1", "m2"), secondary)));
    }

    private LlmRouterService router(int maxConcurrent, long gateTimeoutMs) {
        ChatModelRegistry registry = registry();
        RoutingChatModel routing = new RoutingChatModel(registry, ai, events, new FakeChatModel(List.of(listener)),
                maxConcurrent, gateTimeoutMs);
        return new LlmRouterService(registry, ai, new ByokModelCache(listener), routing);
    }

    private LlmRouterService router() {
        return router(8, 1000L);
    }

    private static RuntimeException server(int status) {
        return new InternalServerException(new HttpException(status, "boom"));
    }

    private List<LlmProviderFailureEvent> publishedEvents(int expected) {
        ArgumentCaptor<LlmProviderFailureEvent> captor = ArgumentCaptor.forClass(LlmProviderFailureEvent.class);
        verify(events, times(expected)).publishEvent(captor.capture());
        return captor.getAllValues();
    }

    // ── Spec 048 routing ────────────────────────────────────────────────────

    @Test
    void primaryHealthy_neverTouchesSecondary() {
        primary.thenAnswer("ok");

        LlmCompletionResult result = router().completeWithRequest(1L, "sys", HISTORY);

        assertThat(result.response().content()).isEqualTo("ok");
        assertThat(result.response().provider()).isEqualTo("primary");
        assertThat(result.response().model()).isEqualTo("m1");
        assertThat(secondary.calls()).isZero();
        verify(events, never()).publishEvent(any());
    }

    @Test
    void primaryFails_failsOverToSecondary_andPublishesFailureEvent() {
        primary.thenThrow(server(500));
        secondary.thenAnswer("ok");

        LlmCompletionResult result = router().completeWithRequest(1L, "sys", HISTORY);

        assertThat(result.response().content()).isEqualTo("ok");
        assertThat(result.response().provider()).isEqualTo("secondary");
        assertThat(primary.calls()).isEqualTo(1);
        assertThat(secondary.calls()).isEqualTo(1);
        LlmProviderFailureEvent event = publishedEvents(1).get(0);
        assertThat(event.provider()).isEqualTo("primary");
        assertThat(event.category()).isEqualTo(LlmErrorCategory.SERVER);
        assertThat(event.terminal()).isFalse();
        // the usage row is attributed to the provider that actually answered
        verify(tracking, times(1)).track(eq(1L), any(), eq(LlmSource.PLATFORM_PROXY),
                eq("secondary"), eq("m2"), eq("UNSPECIFIED"), any(), anyLong());
    }

    @Test
    void bothFail_eachTriedExactlyOnce_noLoop_throwsFriendlyError() {
        primary.thenThrow(new RateLimitException(new HttpException(429, "quota")));
        secondary.thenThrow(new TimeoutException("connect timed out"));

        assertThatThrownBy(() -> router().completeWithRequest(1L, "sys", HISTORY))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessage("AI service temporarily unavailable");

        assertThat(primary.calls()).isEqualTo(1);
        assertThat(secondary.calls()).isEqualTo(1);
        List<LlmProviderFailureEvent> published = publishedEvents(2);
        assertThat(published.get(0).category()).isEqualTo(LlmErrorCategory.RATE_LIMIT_QUOTA);
        assertThat(published.get(0).terminal()).isFalse();
        assertThat(published.get(1).category()).isEqualTo(LlmErrorCategory.TIMEOUT);
        assertThat(published.get(1).terminal()).isTrue();
        verify(tracking, never()).track(any(), any(), any(), anyString(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void reverseDirection_secondaryFirstWhenConfigured_failsBackToPrimary() {
        ai.getRouting().setProviders(List.of("secondary", "primary"));
        secondary.thenThrow(server(502));
        primary.thenAnswer("ok");

        LlmCompletionResult result = router().completeWithRequest(1L, "sys", HISTORY);

        assertThat(result.response().content()).isEqualTo("ok");
        assertThat(secondary.calls()).isEqualTo(1);
        assertThat(primary.calls()).isEqualTo(1);
    }

    @Test
    void failoverDisabled_singleAttemptOnly() {
        ai.getRouting().setFailoverEnabled(false);
        primary.thenThrow(server(500));

        assertThatThrownBy(() -> router().completeWithRequest(1L, "sys", HISTORY))
                .isInstanceOf(LlmUnavailableException.class);

        assertThat(primary.calls()).isEqualTo(1);
        assertThat(secondary.calls()).isZero();
        assertThat(publishedEvents(1).get(0).terminal()).isTrue();
    }

    @Test
    void routingDisabled_usesDefaultProviderOnly() {
        ai.getRouting().setEnabled(false);
        primary.thenThrow(server(500));

        assertThatThrownBy(() -> router().completeWithRequest(1L, "sys", HISTORY))
                .isInstanceOf(LlmUnavailableException.class);

        assertThat(primary.calls()).isEqualTo(1);
        assertThat(secondary.calls()).isZero();
    }

    @Test
    void providerOverride_neverFailsOver() {
        secondary.thenThrow(server(500));

        assertThatThrownBy(() -> router().completeWithRequest(1L, "secondary", null, "sys", HISTORY))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessage("AI service temporarily unavailable");

        assertThat(secondary.calls()).isEqualTo(1);
        assertThat(primary.calls()).isZero();
        LlmProviderFailureEvent event = publishedEvents(1).get(0);
        assertThat(event.provider()).isEqualTo("secondary");
        assertThat(event.terminal()).isTrue();
    }

    @Test
    void unknownOverride_fallsBackToDefaultProvider() {
        primary.thenAnswer("ok");

        LlmCompletionResult result = router().completeWithRequest(1L, "ghost", null, "sys", HISTORY);

        assertThat(result.response().provider()).isEqualTo("primary");
        assertThat(secondary.calls()).isZero();
    }

    @Test
    void loadBalancing_weightedSplitDistributesAcrossProviders() {
        ai.getRouting().setLoadBalancingEnabled(true);
        ai.getRouting().setWeights(List.of(3, 1));
        primary.always(() -> ScriptedChatModel.answer("ok", 10, 5));
        secondary.always(() -> ScriptedChatModel.answer("ok2", 10, 5));

        LlmRouterService router = router();
        for (int i = 0; i < 8; i++) {
            router.completeWithRequest(1L, "sys", List.of(new LlmChatMessage("user", "q" + i)));
        }

        // Weights 3:1 over 8 ticks → 6 primary, 2 secondary.
        assertThat(primary.calls()).isEqualTo(6);
        assertThat(secondary.calls()).isEqualTo(2);
    }

    @Test
    void unknownCandidatesAreSkipped_fallsBackToDefault() {
        ai.getRouting().setProviders(List.of("ghost", "phantom"));
        primary.thenAnswer("ok");

        LlmCompletionResult result = router().completeWithRequest(1L, "sys", HISTORY);

        assertThat(result.response().content()).isEqualTo("ok");
        assertThat(primary.calls()).isEqualTo(1);
    }

    @Test
    void modelOverride_isSentToTheProviderAndRecorded() {
        primary.thenAnswer("ok");

        LlmCompletionResult result = router().completeWithRequest(1L, null, "m1-large", "sys", HISTORY);

        assertThat(primary.requests.get(0).modelName()).isEqualTo("m1-large");
        assertThat(primary.requests.get(0).maxOutputTokens()).isEqualTo(ai.getChat().getMaxTokens());
        assertThat(primary.requests.get(0).temperature()).isEqualTo(ai.getChat().getTemperature());
        assertThat(result.response().model()).isEqualTo("m1-large");
        assertThat(result.request().modelOverride()).isEqualTo("m1-large");
    }

    // ── main v1.93.1: provider error relayed as 200 content ─────────────────

    @Test
    void errorAsContent_isTreatedAsFailure_failsOverAndNeverReachesCaller() {
        // claude-proxy relays a failed CLI run as HTTP 200 content.
        primary.thenAnswer("API Error: Sonnet 5.5's safeguards flagged this message. Request ID: req_x");
        secondary.thenAnswer("ok");

        LlmCompletionResult result = router().completeWithRequest(1L, "sys", HISTORY);

        assertThat(result.response().content()).isEqualTo("ok");
        List<LlmProviderFailureEvent> published = publishedEvents(1);
        assertThat(published.get(0).category()).isEqualTo(LlmErrorCategory.ERROR_IN_BODY);
        // only the answer that reached the caller is tracked
        verify(tracking, times(1)).track(eq(1L), any(), eq(LlmSource.PLATFORM_PROXY),
                eq("secondary"), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void errorAsContent_withoutFailover_throwsFriendlyError() {
        ai.getRouting().setFailoverEnabled(false);
        primary.thenAnswer("API Error: 500 internal");

        assertThatThrownBy(() -> router().completeWithRequest(1L, "sys", HISTORY))
                .isInstanceOf(LlmUnavailableException.class)
                .hasMessage("AI service temporarily unavailable");
        verify(tracking, never()).track(any(), any(), any(), anyString(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void emptyContent_isTreatedAsFailure() {
        ai.getRouting().setFailoverEnabled(false);
        primary.thenAnswer("   ");

        assertThatThrownBy(() -> router().completeWithRequest(1L, "sys", HISTORY))
                .isInstanceOf(LlmUnavailableException.class);
        assertThat(publishedEvents(1).get(0).category()).isEqualTo(LlmErrorCategory.ERROR_IN_BODY);
    }

    // ── concurrency gate ────────────────────────────────────────────────────

    @Test
    void gateTimeout_isTerminal_noFailover_noEvent() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        primary.always(() -> {
            entered.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return ScriptedChatModel.answer("slow", 1, 1);
        });
        LlmRouterService router = router(1, 100L);

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<LlmCompletionResult> holder = pool.submit(() -> router.completeWithRequest(1L, "sys", HISTORY));
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> router.completeWithRequest(1L, "sys", HISTORY))
                    .isInstanceOf(LlmUnavailableException.class)
                    .hasMessage("AI service is at capacity, please retry shortly");

            release.countDown();
            assertThat(holder.get(5, TimeUnit.SECONDS).response().content()).isEqualTo("slow");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertThat(primary.calls()).isEqualTo(1);
        assertThat(secondary.calls()).isZero();
        verify(events, never()).publishEvent(any());
        // the permit was released: the next call goes through
        primary.always(() -> ScriptedChatModel.answer("after", 1, 1));
        assertThat(router.completeWithRequest(1L, "sys", HISTORY).response().content()).isEqualTo("after");
    }

    // ── Spec 037 fake decorator ─────────────────────────────────────────────

    /** v1.61.1 REGRESSION CATCH (T-023): a synthetic success still goes through track(). */
    @Test
    void fakeOk_shortCircuitsTheProvider_andStillTracksUsage() {
        FakeLlmHolder.set(FakeLlmBehavior.OK);

        LlmCompletionResult result = router().completeWithRequest(42L, "system prompt", HISTORY);

        assertThat(result.response().content()).isEqualTo(FakeChatModel.OK_CONTENT);
        assertThat(primary.calls()).isZero();
        verify(tracking, times(1)).track(eq(42L), any(), eq(LlmSource.PLATFORM_PROXY),
                eq("primary"), eq("m1"), anyString(), any(), anyLong());
    }

    @Test
    void fakeOk_keepsTheRealProviderAndModelLabels_andCannedTokens() {
        FakeLlmHolder.set(FakeLlmBehavior.OK);

        LlmCompletionResult result = router().completeWithRequest(42L, "sys", HISTORY);

        LlmResponse response = result.response();
        assertThat(response.provider()).isEqualTo("primary");
        assertThat(response.model()).isEqualTo("m1");
        assertThat(response.inputTokens()).isEqualTo(42);
        assertThat(response.outputTokens()).isEqualTo(10);
        assertThat(response.totalTokens()).isEqualTo(52);
        LlmRequest request = result.request();
        assertThat(request.tenantId()).isEqualTo(42L);
    }

    @Test
    void fakeUnavailable_throws_tracksNothing_andSuppressesEvents_evenAcrossFailover() {
        FakeLlmHolder.set(FakeLlmBehavior.UNAVAILABLE);

        assertThatThrownBy(() -> router().completeWithRequest(42L, "sys", HISTORY))
                .isInstanceOf(LlmUnavailableException.class);

        assertThat(primary.calls()).isZero();
        assertThat(secondary.calls()).isZero();
        verify(events, never()).publishEvent(any());
        verify(tracking, never()).track(any(), any(), any(), anyString(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void fakeGarbage_returnsBadJson_andStillTracksUsage() {
        FakeLlmHolder.set(FakeLlmBehavior.GARBAGE);

        LlmCompletionResult result = router().completeWithRequest(42L, "sys", HISTORY);

        assertThat(result.response().content()).contains("unexpected_key");
        assertThat(primary.calls()).isZero();
        verify(tracking, times(1)).track(any(), any(), any(), anyString(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void emptyHolder_callsTheRealModel_andTracksUsage() {
        primary.thenAnswer("real-content");

        LlmCompletionResult result = router().completeWithRequest(42L, "sys", HISTORY);

        assertThat(result.response().content()).isEqualTo("real-content");
        assertThat(primary.calls()).isEqualTo(1);
        verify(tracking, times(1)).track(any(), any(), any(), anyString(), anyString(), anyString(), any(), anyLong());
    }

    // ── branch accessor ─────────────────────────────────────────────────────

    @Test
    void chatModelAccessor_isRoutedTrackedAndUsesTheCallerScope() {
        primary.thenThrow(server(503));
        secondary.thenAnswer("from-accessor");
        ChatModel model = router().chatModel(null, null);

        String answer;
        try (var ignored = LlmCallContext.open(7L, 70L, "STRUCTURED", LlmSource.PLATFORM_PROXY, null)) {
            ChatResponse response = model.chat(dev.langchain4j.model.chat.request.ChatRequest.builder()
                    .messages(dev.langchain4j.data.message.UserMessage.from("hi")).build());
            answer = response.aiMessage().text();
        }

        assertThat(answer).isEqualTo("from-accessor");
        assertThat(secondary.requests.get(0).maxOutputTokens()).isEqualTo(ai.getChat().getMaxTokens());
        verify(tracking).track(eq(7L), eq(70L), eq(LlmSource.PLATFORM_PROXY), eq("secondary"), eq("m2"),
                eq("STRUCTURED"), any(), anyLong());
        assertThat(LlmCallContext.current()).isNull();
    }

    @Test
    void chatModelAccessor_withProvider_neverFailsOver() {
        secondary.thenThrow(server(500));
        ChatModel model = router().chatModel("secondary", "m2-mini");

        assertThatThrownBy(() -> model.chat("hi")).isInstanceOf(LlmUnavailableException.class);

        assertThat(secondary.requests.get(0).modelName()).isEqualTo("m2-mini");
        assertThat(primary.calls()).isZero();
    }
}
