package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmClient;
import com.interviewme.aichat.client.LlmClientRegistry;
import com.interviewme.aichat.client.LlmCompletionResult;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.event.LlmProviderFailureEvent;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.resilience.LlmErrorCategory;
import com.interviewme.aichat.resilience.LlmErrorClassifier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 048 — routing pipeline: weighted load balancing, single-pass failover
 * (no loops), error classification, and failure-event publishing.
 */
class LlmRouterServiceRoutingTest {

    private LlmClient primary;
    private LlmClient secondary;
    private LlmUsageTrackingService usageTrackingService;
    private ApplicationEventPublisher events;
    private AiProperties aiProperties;

    private static final LlmResponse OK = new LlmResponse("ok", 10, 5, 15, "primary", "m1", 100);

    @BeforeEach
    void setUp() {
        primary = mock(LlmClient.class);
        when(primary.getProvider()).thenReturn("primary");
        when(primary.getModel()).thenReturn("m1");

        secondary = mock(LlmClient.class);
        when(secondary.getProvider()).thenReturn("secondary");
        when(secondary.getModel()).thenReturn("m2");

        usageTrackingService = mock(LlmUsageTrackingService.class);
        events = mock(ApplicationEventPublisher.class);

        aiProperties = new AiProperties();
        aiProperties.setDefaultProvider("primary");
        aiProperties.getRouting().setEnabled(true);
        aiProperties.getRouting().setProviders(List.of("primary", "secondary"));
        aiProperties.getRouting().setFailoverEnabled(true);
    }

    private LlmRouterService router() {
        LlmClientRegistry registry = new LlmClientRegistry(
            Map.of("primary", primary, "secondary", secondary), aiProperties);
        return new LlmRouterService(registry, aiProperties, usageTrackingService, events, 8, 1000L);
    }

    @Test
    void primaryHealthy_neverTouchesSecondary() {
        when(primary.complete(any())).thenReturn(OK);

        LlmCompletionResult result = router().completeWithRequest(
            1L, "sys", List.of(new LlmChatMessage("user", "q")));

        assertThat(result.response().content()).isEqualTo("ok");
        verify(secondary, never()).complete(any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void primaryFails_failsOverToSecondary_andPublishesFailureEvent() {
        when(primary.complete(any())).thenThrow(
            HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR, "boom", null, null, null));
        when(secondary.complete(any())).thenReturn(OK);

        LlmCompletionResult result = router().completeWithRequest(
            1L, "sys", List.of(new LlmChatMessage("user", "q")));

        assertThat(result.response().content()).isEqualTo("ok");
        verify(primary, times(1)).complete(any());
        verify(secondary, times(1)).complete(any());

        ArgumentCaptor<LlmProviderFailureEvent> captor = ArgumentCaptor.forClass(LlmProviderFailureEvent.class);
        verify(events, times(1)).publishEvent(captor.capture());
        assertThat(captor.getValue().provider()).isEqualTo("primary");
        assertThat(captor.getValue().category()).isEqualTo(LlmErrorCategory.SERVER);
        assertThat(captor.getValue().terminal()).isFalse();
    }

    @Test
    void bothFail_eachTriedExactlyOnce_noLoop_throwsFriendlyError() {
        when(primary.complete(any())).thenThrow(
            HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS, "quota", null, null, null));
        when(secondary.complete(any())).thenThrow(
            new ResourceAccessException("connect timed out"));

        assertThatThrownBy(() -> router().completeWithRequest(
            1L, "sys", List.of(new LlmChatMessage("user", "q"))))
            .isInstanceOf(LlmUnavailableException.class)
            .hasMessage("AI service temporarily unavailable");

        // No loops: each provider exactly once.
        verify(primary, times(1)).complete(any());
        verify(secondary, times(1)).complete(any());

        ArgumentCaptor<LlmProviderFailureEvent> captor = ArgumentCaptor.forClass(LlmProviderFailureEvent.class);
        verify(events, times(2)).publishEvent(captor.capture());
        List<LlmProviderFailureEvent> published = captor.getAllValues();
        assertThat(published.get(0).category()).isEqualTo(LlmErrorCategory.RATE_LIMIT_QUOTA);
        assertThat(published.get(0).terminal()).isFalse();
        assertThat(published.get(1).category()).isEqualTo(LlmErrorCategory.TIMEOUT);
        assertThat(published.get(1).terminal()).isTrue();
    }

    @Test
    void errorAsContent_isTreatedAsFailure_failsOverAndNeverReachesCaller() {
        // Spec 053 — claude-proxy relays a failed CLI run as HTTP 200 content.
        when(primary.complete(any())).thenReturn(new LlmResponse(
            "API Error: Sonnet 5.5's safeguards flagged this message. Request ID: req_x",
            0, 0, 0, "primary", "m1", 100));
        when(secondary.complete(any())).thenReturn(OK);

        LlmCompletionResult result = router().completeWithRequest(
            1L, "sys", List.of(new LlmChatMessage("user", "q")));

        assertThat(result.response().content()).isEqualTo("ok");
        ArgumentCaptor<LlmProviderFailureEvent> captor = ArgumentCaptor.forClass(LlmProviderFailureEvent.class);
        verify(events, times(1)).publishEvent(captor.capture());
        assertThat(captor.getValue().category()).isEqualTo(LlmErrorCategory.ERROR_IN_BODY);
    }

    @Test
    void errorAsContent_withoutFailover_throwsFriendlyError() {
        aiProperties.getRouting().setFailoverEnabled(false);
        when(primary.complete(any())).thenReturn(new LlmResponse(
            "API Error: 500 internal", 0, 0, 0, "primary", "m1", 100));

        assertThatThrownBy(() -> router().completeWithRequest(
            1L, "sys", List.of(new LlmChatMessage("user", "q"))))
            .isInstanceOf(LlmUnavailableException.class)
            .hasMessage("AI service temporarily unavailable");
        verify(usageTrackingService, never()).track(any(), any(), any(), any(), any(), any(), any(), anyLong());
    }

    @Test
    void reverseDirection_secondaryFirstWhenConfigured_failsBackToPrimary() {
        aiProperties.getRouting().setProviders(List.of("secondary", "primary"));
        when(secondary.complete(any())).thenThrow(
            HttpServerErrorException.create(HttpStatus.BAD_GATEWAY, "down", null, null, null));
        when(primary.complete(any())).thenReturn(OK);

        LlmCompletionResult result = router().completeWithRequest(
            1L, "sys", List.of(new LlmChatMessage("user", "q")));

        assertThat(result.response().content()).isEqualTo("ok");
        verify(secondary, times(1)).complete(any());
        verify(primary, times(1)).complete(any());
    }

    @Test
    void failoverDisabled_singleAttemptOnly() {
        aiProperties.getRouting().setFailoverEnabled(false);
        when(primary.complete(any())).thenThrow(
            HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR, "boom", null, null, null));

        assertThatThrownBy(() -> router().completeWithRequest(
            1L, "sys", List.of(new LlmChatMessage("user", "q"))))
            .isInstanceOf(LlmUnavailableException.class);

        verify(primary, times(1)).complete(any());
        verify(secondary, never()).complete(any());
    }

    @Test
    void routingDisabled_usesDefaultProviderOnly() {
        aiProperties.getRouting().setEnabled(false);
        when(primary.complete(any())).thenThrow(
            HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR, "boom", null, null, null));

        assertThatThrownBy(() -> router().completeWithRequest(
            1L, "sys", List.of(new LlmChatMessage("user", "q"))))
            .isInstanceOf(LlmUnavailableException.class);

        verify(primary, times(1)).complete(any());
        verify(secondary, never()).complete(any());
    }

    @Test
    void providerOverride_neverFailsOver() {
        when(secondary.complete(any())).thenThrow(
            HttpServerErrorException.create(HttpStatus.INTERNAL_SERVER_ERROR, "boom", null, null, null));

        assertThatThrownBy(() -> router().completeWithRequest(
            1L, "secondary", null, "sys", List.of(new LlmChatMessage("user", "q"))))
            .isInstanceOf(LlmUnavailableException.class);

        verify(secondary, times(1)).complete(any());
        verify(primary, never()).complete(any());
    }

    @Test
    void loadBalancing_weightedSplitDistributesAcrossProviders() {
        aiProperties.getRouting().setLoadBalancingEnabled(true);
        aiProperties.getRouting().setWeights(List.of(3, 1));
        when(primary.complete(any())).thenReturn(OK);
        when(secondary.complete(any())).thenReturn(
            new LlmResponse("ok2", 10, 5, 15, "secondary", "m2", 100));

        LlmRouterService router = router();
        for (int i = 0; i < 8; i++) {
            router.completeWithRequest(1L, "sys", List.of(new LlmChatMessage("user", "q" + i)));
        }

        // Weights 3:1 over 8 ticks → 6 primary, 2 secondary.
        verify(primary, times(6)).complete(any());
        verify(secondary, times(2)).complete(any());
    }

    @Test
    void unknownCandidatesAreSkipped_fallsBackToDefault() {
        aiProperties.getRouting().setProviders(List.of("ghost", "phantom"));
        when(primary.complete(any())).thenReturn(OK);

        LlmCompletionResult result = router().completeWithRequest(
            1L, "sys", List.of(new LlmChatMessage("user", "q")));

        assertThat(result.response().content()).isEqualTo("ok");
        verify(primary, times(1)).complete(any());
    }

    @Test
    void errorClassifier_mapsStatusesToCategories() {
        assertThat(LlmErrorClassifier.classify(
            HttpClientErrorException.create(HttpStatus.TOO_MANY_REQUESTS, "q", null, null, null)))
            .isEqualTo(LlmErrorCategory.RATE_LIMIT_QUOTA);
        assertThat(LlmErrorClassifier.classify(
            HttpClientErrorException.create(HttpStatus.UNAUTHORIZED, "a", null, null, null)))
            .isEqualTo(LlmErrorCategory.AUTH);
        assertThat(LlmErrorClassifier.classify(
            HttpServerErrorException.create(HttpStatus.SERVICE_UNAVAILABLE, "s", null, null, null)))
            .isEqualTo(LlmErrorCategory.SERVER);
        assertThat(LlmErrorClassifier.classify(new ResourceAccessException("timeout")))
            .isEqualTo(LlmErrorCategory.TIMEOUT);
        assertThat(LlmErrorClassifier.classify(
            HttpClientErrorException.create(HttpStatus.NOT_FOUND, "model missing", null, null, null)))
            .isEqualTo(LlmErrorCategory.CLIENT);
        assertThat(LlmErrorClassifier.classify(new RuntimeException(
            new ResourceAccessException("nested timeout"))))
            .isEqualTo(LlmErrorCategory.TIMEOUT);
        assertThat(LlmErrorClassifier.classify(new IllegalStateException("weird")))
            .isEqualTo(LlmErrorCategory.UNKNOWN);
    }
}
