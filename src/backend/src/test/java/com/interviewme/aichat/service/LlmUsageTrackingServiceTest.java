package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.kit.LlmUsageEventRecorder;
import com.interviewme.aichat.model.LlmUsageEvent;
import com.interviewme.aichat.repository.LlmUsageEventRepository;
import com.interviewme.aichat.telemetry.LlmUsageContext;
import io.github.fhgomes.fhgkit.llm.AiCallOutcome;
import io.github.fhgomes.fhgkit.llm.AiUsageEvent;
import io.github.fhgomes.fhgkit.llm.AiUsageRecorder;
import io.github.fhgomes.fhgkit.llm.CostEstimate;
import io.github.fhgomes.fhgkit.llm.ModelRef;
import io.github.fhgomes.fhgkit.llm.TokenUsage;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Spec 049 — the write path is the one place the whole feature can go wrong silently:
 * a missing cost snapshot makes every downstream aggregate zero, a leaked exception
 * breaks the chat request the telemetry was describing.
 *
 * <p>fhg-kit alignment (wave 1): the service now builds a kit {@code AiUsageEvent} and
 * hands it to the {@link LlmUsageEventRecorder}; the row assertions below are unchanged
 * and run through the real adapter so the end-to-end mapping stays pinned.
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

        service = new LlmUsageTrackingService(pricingService, new LlmUsageEventRecorder(repository, provider));
    }

    @AfterEach
    void tearDown() {
        LlmUsageContext.clear();
    }

    private static LlmResponse response() {
        return new LlmResponse("hi", 1_000, 200, 1_200, "openai", "claude-sonnet-5", 850L);
    }

    private static CostEstimate priced(String in, String out, String total, String pricedAs) {
        return new CostEstimate(CostEstimate.Status.ESTIMATED, "USD",
            new BigDecimal(in), new BigDecimal(out), new BigDecimal(total), pricedAs);
    }

    private static CostEstimate unknownModel() {
        return new CostEstimate(CostEstimate.Status.UNKNOWN_MODEL, "USD",
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null);
    }

    private void pricing(CostEstimate estimate) {
        when(pricingService.estimate(any(ModelRef.class), any(TokenUsage.class))).thenReturn(estimate);
    }

    private LlmUsageEvent captureSaved() {
        ArgumentCaptor<LlmUsageEvent> captor = ArgumentCaptor.forClass(LlmUsageEvent.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void track_snapshotsTheCostEstimateOntoTheRow() {
        pricing(priced("0.003000", "0.003000", "0.006000", "claude-sonnet-5"));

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
    void track_writesTheSameColumnsAsBefore() {
        pricing(priced("0.003000", "0.003000", "0.006000", "claude-sonnet-5"));

        service.track(1L, 7L, LlmSource.BYOK_USER, "openai", "claude-sonnet-5",
            "PROFILE_CHAT", response(), 850L);

        LlmUsageEvent saved = captureSaved();
        assertThat(saved.getTenantId()).isEqualTo(1L);
        assertThat(saved.getUserId()).isEqualTo(7L);
        assertThat(saved.getSource()).isEqualTo("BYOK_USER");
        assertThat(saved.getProvider()).isEqualTo("openai");
        assertThat(saved.getModel()).isEqualTo("claude-sonnet-5");
        assertThat(saved.getRequestKind()).isEqualTo("PROFILE_CHAT");
        assertThat(saved.getInputTokens()).isEqualTo(1_000);
        assertThat(saved.getOutputTokens()).isEqualTo(200);
        assertThat(saved.getTotalTokens()).isEqualTo(1_200);
        assertThat(saved.getLatencyMs()).isEqualTo(850);
        assertThat(saved.getCreatedAt()).isNotNull();
    }

    @Test
    void track_preservesProviderTotalTokensVerbatim() {
        pricing(unknownModel());
        // Prompt-cache attribution: total != input + output must survive the kit event.
        LlmResponse cached = new LlmResponse("hi", 100, 50, 999, "openai", "m", 10L);

        service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "m", "PROFILE_CHAT", cached, 10L);

        assertThat(captureSaved().getTotalTokens()).isEqualTo(999);
    }

    @Test
    void track_unpricedModel_recordsZeroCostAndFlagsIt() {
        pricing(unknownModel());

        service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "ollama", "mystery-model",
            "PROFILE_CHAT", response(), 100L);

        LlmUsageEvent saved = captureSaved();
        // Zero, not null: SUM() over the ledger must never have to COALESCE, and the
        // priced=false flag is what lets the dashboard warn that totals understate.
        assertThat(saved.getEstTotalCost()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(saved.getPriced()).isFalse();
        assertThat(saved.getPricingModel()).isEqualTo("mystery-model");
        assertThat(saved.getTotalTokens()).isEqualTo(1_200);
    }

    @Test
    void track_nullEstimate_isTreatedAsUnpriced() {
        pricing(null);

        service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "ollama", "m", "PROFILE_CHAT", response(), 100L);

        LlmUsageEvent saved = captureSaved();
        assertThat(saved.getEstTotalCost()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(saved.getPriced()).isFalse();
        assertThat(saved.getPricingModel()).isEqualTo("m");
    }

    @Test
    void track_stampsTheConversationScopeWhenOneIsOpen() {
        pricing(unknownModel());

        try (LlmUsageContext.Handle ignored = LlmUsageContext.open(55L, "JOB", 4)) {
            LlmUsageContext.stampPromptHash("abcdef0123456789");
            service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "m",
                "JOB_FIT_CHAT", response(), 10L);
        }

        LlmUsageEvent saved = captureSaved();
        assertThat(saved.getChatSessionId()).isEqualTo(55L);
        assertThat(saved.getSessionKind()).isEqualTo("JOB");
        assertThat(saved.getTurnIndex()).isEqualTo(4);
        assertThat(saved.getPromptHash()).isEqualTo("abcdef0123456789");
    }

    @Test
    void track_leavesConversationColumnsNullForNonConversationalCalls() {
        pricing(unknownModel());

        service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "m",
            "SALARY_SUGGESTION", response(), 10L);

        LlmUsageEvent saved = captureSaved();
        assertThat(saved.getChatSessionId()).isNull();
        assertThat(saved.getSessionKind()).isNull();
        assertThat(saved.getTurnIndex()).isNull();
        assertThat(saved.getPromptHash()).isNull();
    }

    @Test
    void track_emitsGenAiTokenMeters() {
        pricing(priced("0.001", "0.002", "0.003", "claude-sonnet-5"));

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
        verifyNoInteractions(pricingService);
    }

    @Test
    void track_neverPropagatesAFailure() {
        // Telemetry must not be able to fail the chat request that produced it.
        when(pricingService.estimate(any(ModelRef.class), any(TokenUsage.class)))
            .thenThrow(new IllegalStateException("pricing blew up"));

        assertThatCode(() -> service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "m",
            "PROFILE_CHAT", response(), 10L)).doesNotThrowAnyException();

        verify(repository, never()).save(any());
    }

    @Test
    void track_recorderFailure_isSwallowedByTheSafeWrapper() {
        pricing(unknownModel());
        when(repository.save(any())).thenThrow(new IllegalStateException("db down"));

        assertThatCode(() -> service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "m",
            "PROFILE_CHAT", response(), 10L)).doesNotThrowAnyException();
    }

    // ---- the kit event itself ---------------------------------------------------

    @Test
    void toEvent_carriesEverythingTheRowNeeds() {
        CostEstimate cost = priced("0.003000", "0.003000", "0.006000", "claude-sonnet-5");
        pricing(cost);
        List<AiUsageEvent> seen = new ArrayList<>();
        AiUsageRecorder spy = seen::add;
        LlmUsageTrackingService tracking = new LlmUsageTrackingService(pricingService, spy);

        try (LlmUsageContext.Handle ignored = LlmUsageContext.open(55L, "JOB", 4)) {
            LlmUsageContext.stampPromptHash("abcdef0123456789");
            tracking.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "claude-sonnet-5",
                "PROFILE_CHAT", response(), 850L);
        }

        assertThat(seen).hasSize(1);
        AiUsageEvent event = seen.get(0);
        assertThat(event.model()).isEqualTo(new ModelRef("openai", "claude-sonnet-5"));
        assertThat(event.purpose()).isEqualTo("PROFILE_CHAT");
        assertThat(event.outcome()).isEqualTo(AiCallOutcome.OK);
        assertThat(event.isSuccess()).isTrue();
        assertThat(event.tokens()).isEqualTo(TokenUsage.exact(1_000, 200));
        assertThat(event.tokens().estimated()).isFalse();
        assertThat(event.latency()).isEqualTo(Duration.ofMillis(850));
        assertThat(event.tenantId()).isEqualTo("1");
        assertThat(event.userId()).isEqualTo("7");
        assertThat(event.correlationId()).isEqualTo("55");
        assertThat(event.attributes()).containsExactlyInAnyOrderEntriesOf(Map.of(
            LlmUsageEventRecorder.ATTR_SOURCE, "PLATFORM_PROXY",
            LlmUsageEventRecorder.ATTR_TOTAL_TOKENS, "1200",
            LlmUsageEventRecorder.ATTR_SESSION_KIND, "JOB",
            LlmUsageEventRecorder.ATTR_TURN_INDEX, "4",
            LlmUsageEventRecorder.ATTR_PROMPT_HASH, "abcdef0123456789"));
        assertThat(event.cost()).isSameAs(cost);
        assertThat(event.errorType()).isNull();
    }

    @Test
    void toEvent_outsideAConversation_hasNoCorrelationAndNoScopeAttributes() {
        pricing(unknownModel());
        List<AiUsageEvent> seen = new ArrayList<>();
        new LlmUsageTrackingService(pricingService, seen::add)
            .track(1L, null, LlmSource.PLATFORM_PROXY, "openai", "m", "SALARY_SUGGESTION", response(), 10L);

        AiUsageEvent event = seen.get(0);
        assertThat(event.userId()).isNull();
        assertThat(event.correlationId()).isNull();
        assertThat(event.attributes().keySet()).containsExactlyInAnyOrder(
            LlmUsageEventRecorder.ATTR_SOURCE, LlmUsageEventRecorder.ATTR_TOTAL_TOKENS);
    }
}
