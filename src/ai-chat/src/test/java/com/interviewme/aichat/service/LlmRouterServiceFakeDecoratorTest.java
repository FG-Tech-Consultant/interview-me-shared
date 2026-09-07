package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmClient;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.testharness.FakeLlmBehavior;
import com.interviewme.aichat.testharness.FakeLlmClient;
import com.interviewme.aichat.testharness.FakeLlmHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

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
 * Spec 037 — exercises the chaos-via-flag decorator hook inside
 * {@link LlmRouterService#completeWithRequest}.
 *
 * <p><b>v1.61.1 REGRESSION CATCH (Risk R6):</b> {@link #okBehavior_stillCallsUsageTrackingService_evenWhenSynthetic}
 * verifies that even when the holder is populated and the real client is bypassed,
 * {@link LlmUsageTrackingService#track} STILL fires. This is the critical
 * acceptance criterion T-023 — without it, the harness would mask the very
 * regression class it was built to catch (readonly-tx + LLM success → 500).
 */
class LlmRouterServiceFakeDecoratorTest {

    private LlmClient realClient;
    private LlmUsageTrackingService usageTrackingService;
    private LlmRouterService router;

    @BeforeEach
    void setUp() {
        realClient = mock(LlmClient.class);
        when(realClient.getProvider()).thenReturn("openai");
        when(realClient.getModel()).thenReturn("gpt-4o-mini");

        usageTrackingService = mock(LlmUsageTrackingService.class);

        AiProperties aiProperties = new AiProperties();
        aiProperties.setDefaultProvider("openai");
        aiProperties.getChat().setMaxTokens(800);
        aiProperties.getChat().setTemperature(0.3);

        router = new LlmRouterService(
            new com.interviewme.aichat.client.LlmClientRegistry(Map.of("openai", realClient), aiProperties),
            aiProperties, usageTrackingService,
            mock(org.springframework.context.ApplicationEventPublisher.class), 8, 45000L);
    }

    @AfterEach
    void clearHolder() {
        FakeLlmHolder.clear();
    }

    /**
     * <b>v1.61.1 REGRESSION CATCH (T-023, Risk R6):</b> when the harness is in
     * {@link FakeLlmBehavior#OK} mode the synthesized response MUST flow through
     * the same {@code usageTrackingService.track(...)} call site as a real
     * provider response. Otherwise the harness silently masks the readonly-tx +
     * LLM-success regression class that motivated this entire spec.
     */
    @Test
    void okBehavior_stillCallsUsageTrackingService_evenWhenSynthetic() {
        FakeLlmHolder.set(FakeLlmBehavior.OK);

        LlmCompletionResult result = router.completeWithRequest(
            42L, "system prompt", List.of(new LlmChatMessage("user", "hello")));

        // Synthetic response surfaced.
        assertThat(result.response().content()).isEqualTo(FakeLlmClient.OK_CONTENT);
        // Real client NEVER called — decorator short-circuits.
        verify(realClient, never()).complete(any());
        // CRITICAL: usage tracking STILL fires from inside the synthetic path.
        // This is the v1.61.1 regression catch (readonly-tx + LLM success → 500).
        verify(usageTrackingService, times(1)).track(
            eq(42L), any(), eq(LlmSource.PLATFORM_PROXY),
            eq("openai"), eq("gpt-4o-mini"), anyString(),
            any(), anyLong());
    }

    @Test
    void unavailableBehavior_throwsLlmUnavailableException_andDoesNotTrackUsage() {
        FakeLlmHolder.set(FakeLlmBehavior.UNAVAILABLE);

        assertThatThrownBy(() -> router.completeWithRequest(
            42L, "system prompt", List.of(new LlmChatMessage("user", "hi"))))
            .isInstanceOf(LlmUnavailableException.class);

        verify(realClient, never()).complete(any());
        verify(usageTrackingService, never()).track(any(), any(), any(),
            anyString(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void garbageBehavior_returnsBadJsonAndStillTracksUsage() {
        FakeLlmHolder.set(FakeLlmBehavior.GARBAGE);

        LlmCompletionResult result = router.completeWithRequest(
            42L, "system prompt", List.of(new LlmChatMessage("user", "hi")));

        assertThat(result.response().content()).contains("unexpected_key");
        verify(realClient, never()).complete(any());
        // GARBAGE is a "successful" round-trip from the LLM's POV (no exception);
        // downstream parser/validator surfaces the error. So track() still fires.
        verify(usageTrackingService, times(1)).track(any(), any(), any(),
            anyString(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void emptyHolder_callsRealClientAndTracksUsage() {
        FakeLlmHolder.clear();
        when(realClient.complete(any())).thenReturn(
            new LlmResponse("real-content", 5, 7, 12, "openai", "gpt-4o-mini", 100L));

        LlmCompletionResult result = router.completeWithRequest(
            42L, "sys", List.of(new LlmChatMessage("user", "hi")));

        assertThat(result.response().content()).isEqualTo("real-content");
        // Real client WAS called (decorator no-op when holder unset).
        verify(realClient, times(1)).complete(any());
        verify(usageTrackingService, times(1)).track(any(), any(), any(),
            anyString(), anyString(), anyString(), any(), anyLong());
    }

    @Test
    void decoratorPreservesProviderModelOnSyntheticPath_soUsageEventRowsAreAttributedCorrectly() {
        // The synthesized response must be tagged with the REAL client's provider/model
        // (not "fake"/"fake-model-v1") so analytics rollups stay coherent.
        FakeLlmHolder.set(FakeLlmBehavior.OK);

        LlmCompletionResult result = router.completeWithRequest(
            42L, "sys", List.of(new LlmChatMessage("user", "hi")));

        assertThat(result.response().provider()).isEqualTo("openai");
        assertThat(result.response().model()).isEqualTo("gpt-4o-mini");

        AtomicReference<LlmRequest> capturedRequest = new AtomicReference<>(result.request());
        assertThat(capturedRequest.get().tenantId()).isEqualTo(42L);
    }
}
