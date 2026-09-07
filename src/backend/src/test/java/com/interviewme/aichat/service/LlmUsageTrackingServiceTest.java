package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.model.LlmUsageEvent;
import com.interviewme.aichat.repository.LlmUsageEventRepository;
import com.interviewme.aichat.telemetry.LlmUsageContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Spec 049 — the write path is the one place the whole feature can go wrong silently:
 * a missing cost snapshot makes every downstream aggregate zero, a leaked exception
 * breaks the chat request the telemetry was describing.
 */
class LlmUsageTrackingServiceTest {

    private LlmUsageEventRepository repository;
    private LlmPricingService pricingService;
    private MeterRegistry meterRegistry;
    private LlmUsageTrackingService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        repository = mock(LlmUsageEventRepository.class);
        pricingService = mock(LlmPricingService.class);
        meterRegistry = new SimpleMeterRegistry();

        ObjectProvider<MeterRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(meterRegistry);

        service = new LlmUsageTrackingService(repository, pricingService, provider);
    }

    @AfterEach
    void tearDown() {
        LlmUsageContext.clear();
    }

    private static LlmResponse response() {
        return new LlmResponse("hi", 1_000, 200, 1_200, "openai", "claude-sonnet-5", 850L);
    }

    private LlmUsageEvent captureSaved() {
        ArgumentCaptor<LlmUsageEvent> captor = ArgumentCaptor.forClass(LlmUsageEvent.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void track_snapshotsTheCostEstimateOntoTheRow() {
        when(pricingService.estimate(anyString(), anyInt(), anyInt())).thenReturn(new CostEstimate(
            new BigDecimal("0.003000"), new BigDecimal("0.003000"),
            new BigDecimal("0.006000"), "claude-sonnet-5", false));

        service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "claude-sonnet-5",
            "PROFILE_CHAT", response(), 850L);

        LlmUsageEvent saved = captureSaved();
        assertThat(saved.getEstInputCost()).isEqualByComparingTo("0.003000");
        assertThat(saved.getEstOutputCost()).isEqualByComparingTo("0.003000");
        assertThat(saved.getEstTotalCost()).isEqualByComparingTo("0.006000");
        assertThat(saved.getPricingModel()).isEqualTo("claude-sonnet-5");
        assertThat(saved.getPriced()).isTrue();
    }

    @Test
    void track_unpricedModel_recordsZeroCostAndFlagsIt() {
        when(pricingService.estimate(anyString(), anyInt(), anyInt()))
            .thenReturn(CostEstimate.unpriced("mystery-model"));

        service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "ollama", "mystery-model",
            "PROFILE_CHAT", response(), 100L);

        LlmUsageEvent saved = captureSaved();
        // Zero, not null: SUM() over the ledger must never have to COALESCE, and the
        // priced=false flag is what lets the dashboard warn that totals understate.
        assertThat(saved.getEstTotalCost()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(saved.getPriced()).isFalse();
        assertThat(saved.getTotalTokens()).isEqualTo(1_200);
    }

    @Test
    void track_stampsTheConversationScopeWhenOneIsOpen() {
        when(pricingService.estimate(anyString(), anyInt(), anyInt()))
            .thenReturn(CostEstimate.unpriced("m"));

        try (LlmUsageContext.Handle ignored = LlmUsageContext.open(55L, "JOB", 4)) {
            service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "m",
                "JOB_FIT_CHAT", response(), 10L);
        }

        LlmUsageEvent saved = captureSaved();
        assertThat(saved.getChatSessionId()).isEqualTo(55L);
        assertThat(saved.getSessionKind()).isEqualTo("JOB");
        assertThat(saved.getTurnIndex()).isEqualTo(4);
    }

    @Test
    void track_leavesConversationColumnsNullForNonConversationalCalls() {
        when(pricingService.estimate(anyString(), anyInt(), anyInt()))
            .thenReturn(CostEstimate.unpriced("m"));

        service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "m",
            "SALARY_SUGGESTION", response(), 10L);

        LlmUsageEvent saved = captureSaved();
        assertThat(saved.getChatSessionId()).isNull();
        assertThat(saved.getSessionKind()).isNull();
        assertThat(saved.getTurnIndex()).isNull();
    }

    @Test
    void track_emitsGenAiTokenMeters() {
        when(pricingService.estimate(anyString(), anyInt(), anyInt())).thenReturn(new CostEstimate(
            new BigDecimal("0.001"), new BigDecimal("0.002"),
            new BigDecimal("0.003"), "claude-sonnet-5", false));

        service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "claude-sonnet-5",
            "PROFILE_CHAT", response(), 850L);

        double input = meterRegistry.get("gen_ai.client.token.usage")
            .tag("gen_ai.token.type", "input").counter().count();
        double output = meterRegistry.get("gen_ai.client.token.usage")
            .tag("gen_ai.token.type", "output").counter().count();
        double cost = meterRegistry.get("gen_ai.client.cost.usd").counter().count();

        assertThat(input).isEqualTo(1_000d);
        assertThat(output).isEqualTo(200d);
        assertThat(cost).isEqualTo(0.003d);
        assertThat(meterRegistry.get("gen_ai.client.operation.duration").timer().count()).isEqualTo(1L);
    }

    @Test
    void track_nullTenant_writesNothing() {
        service.track(null, 7L, LlmSource.PLATFORM_PROXY, "openai", "m",
            "PROFILE_CHAT", response(), 10L);

        verifyNoInteractions(repository);
    }

    @Test
    void track_neverPropagatesAFailure() {
        // Telemetry must not be able to fail the chat request that produced it.
        when(pricingService.estimate(anyString(), anyInt(), anyInt()))
            .thenThrow(new IllegalStateException("pricing blew up"));

        assertThatCode(() -> service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "m",
            "PROFILE_CHAT", response(), 10L)).doesNotThrowAnyException();

        verify(repository, org.mockito.Mockito.never()).save(any());
    }
}
