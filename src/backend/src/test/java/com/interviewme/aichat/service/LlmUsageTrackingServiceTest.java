package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.model.LlmUsageEvent;
import com.interviewme.aichat.repository.LlmUsageEventRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * impl/langfuse — the ledger write path. On this branch the row carries what the product
 * enforces (tokens per tenant/user/source/kind); cost and conversation coordinates moved to
 * Langfuse, so the row must NOT carry them any more — and a failure must still never leak
 * into the chat request the row describes.
 */
class LlmUsageTrackingServiceTest {

    private LlmUsageEventRepository repository;
    private MeterRegistry meterRegistry;
    private LlmUsageTrackingService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        repository = mock(LlmUsageEventRepository.class);
        meterRegistry = new SimpleMeterRegistry();

        ObjectProvider<MeterRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(meterRegistry);

        service = new LlmUsageTrackingService(repository, provider);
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
    void track_writesTheEnforcementLedgerRow() {
        service.track(1L, 7L, LlmSource.BYOK_USER, "openai", "claude-sonnet-5",
            "JOB_FIT_CHAT", response(), 850L);

        LlmUsageEvent saved = captureSaved();
        assertThat(saved.getTenantId()).isEqualTo(1L);
        assertThat(saved.getUserId()).isEqualTo(7L);
        assertThat(saved.getSource()).isEqualTo("BYOK_USER");
        assertThat(saved.getRequestKind()).isEqualTo("JOB_FIT_CHAT");
        assertThat(saved.getInputTokens()).isEqualTo(1_000);
        assertThat(saved.getOutputTokens()).isEqualTo(200);
        assertThat(saved.getTotalTokens()).isEqualTo(1_200);
        assertThat(saved.getLatencyMs()).isEqualTo(850);
    }

    @Test
    void track_noLongerWritesCostOrConversationColumns() {
        service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "claude-sonnet-5",
            "PROFILE_CHAT", response(), 850L);

        LlmUsageEvent saved = captureSaved();
        // Left to @PrePersist / DB defaults; the analytics live in Langfuse now.
        assertThat(saved.getEstTotalCost()).isNull();
        assertThat(saved.getPricingModel()).isNull();
        assertThat(saved.getChatSessionId()).isNull();
        assertThat(saved.getTurnIndex()).isNull();
        assertThat(saved.getPromptHash()).isNull();
    }

    @Test
    void track_emitsGenAiTokenAndDurationMeters() {
        service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "claude-sonnet-5",
            "PROFILE_CHAT", response(), 850L);

        double input = meterRegistry.get("gen_ai.client.token.usage")
            .tag("gen_ai.token.type", "input").counter().count();
        double output = meterRegistry.get("gen_ai.client.token.usage")
            .tag("gen_ai.token.type", "output").counter().count();

        assertThat(input).isEqualTo(1_000d);
        assertThat(output).isEqualTo(200d);
        assertThat(meterRegistry.get("gen_ai.client.operation.duration").timer().count()).isEqualTo(1L);
        assertThat(meterRegistry.find("gen_ai.client.cost.usd").counter()).isNull();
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
        when(repository.save(any())).thenThrow(new IllegalStateException("db blew up"));

        assertThatCode(() -> service.track(1L, 7L, LlmSource.PLATFORM_PROXY, "openai", "m",
            "PROFILE_CHAT", response(), 10L)).doesNotThrowAnyException();
    }
}
