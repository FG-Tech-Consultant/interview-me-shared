package com.interviewme.aichat.kit;

import com.interviewme.aichat.model.LlmUsageEvent;
import com.interviewme.aichat.repository.LlmUsageEventRepository;
import io.github.fhgomes.fhgkit.llm.AiCallOutcome;
import io.github.fhgomes.fhgkit.llm.AiUsageEvent;
import io.github.fhgomes.fhgkit.llm.AiUsageRecorder;
import io.github.fhgomes.fhgkit.llm.AiUsageRecorders;
import io.github.fhgomes.fhgkit.llm.CostEstimate;
import io.github.fhgomes.fhgkit.llm.ModelRef;
import io.github.fhgomes.fhgkit.llm.TokenUsage;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * fhg-kit alignment, wave 1 — the adapter is the 1:1 claim: a kit event lands on
 * the {@code llm_usage_event} row with the same columns and values Spec 043/049/050
 * wrote, the meters still fire, and a failing write stays inside
 * {@code AiUsageRecorders.safe}.
 */
class LlmUsageEventRecorderTest {

    private static final Instant AT = Instant.parse("2026-10-25T12:34:56Z");
    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private LlmUsageEventRepository repository;
    private MeterRegistry meterRegistry;
    private LlmUsageEventRecorder recorder;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        repository = mock(LlmUsageEventRepository.class);
        meterRegistry = new SimpleMeterRegistry();
        ObjectProvider<MeterRegistry> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(meterRegistry);
        recorder = new LlmUsageEventRecorder(repository, provider);
    }

    private static CostEstimate priced() {
        return new CostEstimate(CostEstimate.Status.ESTIMATED, "USD",
            new BigDecimal("0.003000"), new BigDecimal("0.003000"), new BigDecimal("0.006000"),
            "claude-sonnet-5");
    }

    private static AiUsageEvent.Builder event() {
        return AiUsageEvent.builder()
            .id(ID)
            .occurredAt(AT)
            .model(new ModelRef("openai", "claude-sonnet-5"))
            .purpose("PROFILE_CHAT")
            .outcome(AiCallOutcome.OK)
            .tokens(TokenUsage.exact(1_000, 200))
            .latency(Duration.ofMillis(850))
            .tenantId("1")
            .userId("7")
            .correlationId("55")
            .attribute(LlmUsageEventRecorder.ATTR_SOURCE, "PLATFORM_PROXY")
            .attribute(LlmUsageEventRecorder.ATTR_TOTAL_TOKENS, "1200")
            .attribute(LlmUsageEventRecorder.ATTR_SESSION_KIND, "JOB")
            .attribute(LlmUsageEventRecorder.ATTR_TURN_INDEX, "4")
            .attribute(LlmUsageEventRecorder.ATTR_PROMPT_HASH, "abcdef0123456789")
            .cost(priced());
    }

    private LlmUsageEvent captureSaved() {
        ArgumentCaptor<LlmUsageEvent> captor = ArgumentCaptor.forClass(LlmUsageEvent.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void record_mapsEveryColumnOneToOne() {
        recorder.record(event().build());

        LlmUsageEvent row = captureSaved();
        assertThat(row.getTenantId()).isEqualTo(1L);
        assertThat(row.getUserId()).isEqualTo(7L);
        assertThat(row.getSource()).isEqualTo("PLATFORM_PROXY");
        assertThat(row.getProvider()).isEqualTo("openai");
        assertThat(row.getModel()).isEqualTo("claude-sonnet-5");
        assertThat(row.getRequestKind()).isEqualTo("PROFILE_CHAT");
        assertThat(row.getInputTokens()).isEqualTo(1_000);
        assertThat(row.getOutputTokens()).isEqualTo(200);
        assertThat(row.getTotalTokens()).isEqualTo(1_200);
        assertThat(row.getLatencyMs()).isEqualTo(850);
        assertThat(row.getChatSessionId()).isEqualTo(55L);
        assertThat(row.getSessionKind()).isEqualTo("JOB");
        assertThat(row.getTurnIndex()).isEqualTo(4);
        assertThat(row.getPromptHash()).isEqualTo("abcdef0123456789");
        assertThat(row.getEstInputCost()).isEqualByComparingTo("0.003000");
        assertThat(row.getEstOutputCost()).isEqualByComparingTo("0.003000");
        assertThat(row.getEstTotalCost()).isEqualByComparingTo("0.006000");
        assertThat(row.getPricingModel()).isEqualTo("claude-sonnet-5");
        assertThat(row.getPriced()).isTrue();
        assertThat(row.getCreatedAt()).isEqualTo(OffsetDateTime.ofInstant(AT, ZoneId.systemDefault()));
        assertThat(row.getId()).isNull(); // IDENTITY column, assigned by the database
    }

    @Test
    void record_providerTotalTokensWinsOverInputPlusOutput() {
        // Prompt-cache attribution can make the provider total differ from in + out;
        // the router preserves it verbatim and so must the row.
        recorder.record(event().attribute(LlmUsageEventRecorder.ATTR_TOTAL_TOKENS, "1337").build());
        assertThat(captureSaved().getTotalTokens()).isEqualTo(1337);
    }

    @Test
    void toRow_withoutTotalAttribute_fallsBackToInputPlusOutput() {
        AiUsageEvent minimal = AiUsageEvent.builder()
            .model(new ModelRef("openai", "m")).purpose("K").outcome(AiCallOutcome.OK)
            .tokens(TokenUsage.exact(3, 4)).tenantId("9")
            .attribute(LlmUsageEventRecorder.ATTR_SOURCE, "BYOK_USER")
            .build();
        LlmUsageEvent row = LlmUsageEventRecorder.toRow(minimal);
        assertThat(row.getTotalTokens()).isEqualTo(7);
        assertThat(row.getUserId()).isNull();
        assertThat(row.getChatSessionId()).isNull();
        assertThat(row.getSessionKind()).isNull();
        assertThat(row.getTurnIndex()).isNull();
        assertThat(row.getPromptHash()).isNull();
        assertThat(row.getSource()).isEqualTo("BYOK_USER");
    }

    @Test
    void toRow_unknownModelCost_recordsZeroCostFlagsUnpricedAndEchoesTheModel() {
        CostEstimate unknown = new CostEstimate(CostEstimate.Status.UNKNOWN_MODEL, "USD",
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null);
        LlmUsageEvent row = LlmUsageEventRecorder.toRow(
            event().model(new ModelRef("ollama", "mystery-model")).cost(unknown).build());

        // Zero, not null: SUM() over the ledger must never have to COALESCE, and the
        // priced=false flag is what lets the dashboard warn that totals understate.
        assertThat(row.getEstInputCost()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(row.getEstOutputCost()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(row.getEstTotalCost()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(row.getPriced()).isFalse();
        assertThat(row.getPricingModel()).isEqualTo("mystery-model");
    }

    @Test
    void toRow_nullCost_isTreatedAsUnpriced() {
        LlmUsageEvent row = LlmUsageEventRecorder.toRow(event().cost(null).build());
        assertThat(row.getEstTotalCost()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(row.getPriced()).isFalse();
        assertThat(row.getPricingModel()).isEqualTo("claude-sonnet-5");
    }

    @Test
    void toRow_unknownTokensCost_isUnpricedButKeepsTheMatchedEntry() {
        CostEstimate unknownTokens = new CostEstimate(CostEstimate.Status.UNKNOWN_TOKENS, "USD",
            BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, "claude-sonnet-5");
        LlmUsageEvent row = LlmUsageEventRecorder.toRow(event().cost(unknownTokens).build());
        assertThat(row.getPriced()).isFalse();
        assertThat(row.getPricingModel()).isEqualTo("claude-sonnet-5");
    }

    @Test
    void toRow_nonNumericCorrelationId_leavesChatSessionNull() {
        LlmUsageEvent row = LlmUsageEventRecorder.toRow(event().correlationId("req-abc").build());
        assertThat(row.getChatSessionId()).isNull();
    }

    @Test
    void toRow_missingTenant_isRejected() {
        AiUsageEvent noTenant = event().tenantId(null).build();
        assertThatThrownBy(() -> LlmUsageEventRecorder.toRow(noTenant))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("tenantId");
    }

    @Test
    void record_emitsGenAiMetersExactlyAsBefore() {
        recorder.record(event().build());

        double input = meterRegistry.get("gen_ai.client.token.usage")
            .tag("gen_ai.token.type", "input").counter().count();
        double output = meterRegistry.get("gen_ai.client.token.usage")
            .tag("gen_ai.token.type", "output").counter().count();
        double cost = meterRegistry.get("gen_ai.client.cost.usd")
            .tag("gen_ai.system", "openai").tag("gen_ai.request.model", "claude-sonnet-5")
            .counter().count();

        assertThat(input).isEqualTo(1_000d);
        assertThat(output).isEqualTo(200d);
        assertThat(cost).isEqualTo(0.006d);
        assertThat(meterRegistry.get("gen_ai.client.operation.duration")
            .tag("gen_ai.system", "openai")
            .tag("gen_ai.request.model", "claude-sonnet-5")
            .tag("gen_ai.operation.name", "PROFILE_CHAT")
            .timer().count()).isEqualTo(1L);
    }

    @Test
    void record_withoutMeterRegistry_stillWritesTheRow() {
        @SuppressWarnings("unchecked")
        ObjectProvider<MeterRegistry> none = mock(ObjectProvider.class);
        when(none.getIfAvailable()).thenReturn(null);
        new LlmUsageEventRecorder(repository, none).record(event().build());
        verify(repository).save(any(LlmUsageEvent.class));
    }

    @Test
    void record_repositoryFailure_propagatesSoThatSafeCanCatchIt() {
        when(repository.save(any())).thenThrow(new IllegalStateException("db down"));
        assertThatThrownBy(() -> recorder.record(event().build()))
            .isInstanceOf(IllegalStateException.class);

        AiUsageRecorder safe = AiUsageRecorders.safe(recorder);
        assertThatCode(() -> safe.record(event().build())).doesNotThrowAnyException();
    }
}
