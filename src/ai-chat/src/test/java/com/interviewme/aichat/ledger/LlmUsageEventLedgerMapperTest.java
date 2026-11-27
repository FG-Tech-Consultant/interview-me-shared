package com.interviewme.aichat.ledger;

import io.github.fhgomes.fhgkit.llm.AiCallOutcome;
import io.github.fhgomes.fhgkit.llm.AiUsageEvent;
import io.github.fhgomes.fhgkit.llm.CostEstimate;
import io.github.fhgomes.fhgkit.llm.ledger.export.ExportEventIds;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 056 — row to ledger event. Synthetic rows only: no chat or visitor content exists in this test. */
class LlmUsageEventLedgerMapperTest {

    private static final Instant AT = Instant.parse("2026-11-02T10:15:30.123456Z");
    private final LlmUsageEventLedgerMapper mapper = new LlmUsageEventLedgerMapper();

    private static LlmUsageExportRow row(long id, String kind, boolean priced) {
        return new LlmUsageExportRow(id, AT, 7L, 42L, "PLATFORM_PROXY", "openai", "claude-sonnet-5", kind,
                1200, 340, 5400, "VISITOR_PROFILE", 3, priced,
                new BigDecimal("0.00360000"), new BigDecimal("0.00510000"), new BigDecimal("0.00870000"),
                priced ? "claude-sonnet-5" : "claude-sonnet-5");
    }

    @Test
    void mapsEveryField() {
        AiUsageEvent e = mapper.map(row(42, "visitor_chat", true)).orElseThrow();

        assertThat(e.id()).isEqualTo(ExportEventIds.stable("interviewme", "llm_usage_event", "42"));
        assertThat(e.occurredAt()).isEqualTo(AT);
        assertThat(e.model().provider()).isEqualTo("openai");
        assertThat(e.model().modelId()).isEqualTo("claude-sonnet-5");
        assertThat(e.purpose()).isEqualTo("VISITOR_CHAT");
        assertThat(e.outcome()).isEqualTo(AiCallOutcome.OK);
        assertThat(e.tokens().input()).isEqualTo(1200);
        assertThat(e.tokens().output()).isEqualTo(340);
        assertThat(e.tokens().estimated()).isFalse();
        assertThat(e.latency()).isEqualTo(Duration.ofMillis(5400));
        assertThat(e.tenantId()).isEqualTo("7");
        assertThat(e.userId()).isEqualTo("42");
        assertThat(e.correlationId()).isNull();
        assertThat(e.errorType()).isNull();
    }

    @Test
    void cacheSplitIsZeroBecauseTheTableKeepsNone() {
        AiUsageEvent e = mapper.map(row(1, "chat", true)).orElseThrow();
        assertThat(e.tokens().cacheRead()).isZero();
        assertThat(e.tokens().cacheWrite()).isZero();
    }

    @Test
    void attributesAreExactlySourceSessionKindTurnIndexPricingModel() {
        AiUsageEvent e = mapper.map(row(1, "chat", true)).orElseThrow();
        assertThat(e.attributes()).containsOnlyKeys("source", "sessionKind", "turnIndex", "pricingModel");
        assertThat(e.attributes()).containsEntry("source", "PLATFORM_PROXY")
                .containsEntry("sessionKind", "VISITOR_PROFILE")
                .containsEntry("turnIndex", "3")
                .containsEntry("pricingModel", "claude-sonnet-5");
    }

    @Test
    void nonConversationalRowOmitsTheAbsentAttributes() {
        LlmUsageExportRow r = new LlmUsageExportRow(9, AT, 7L, null, "BYOK_USER", "claude", "claude-opus-5",
                "SALARY_SUGGESTION", 10, 5, null, null, null, false,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null);
        AiUsageEvent e = mapper.map(r).orElseThrow();
        assertThat(e.userId()).isNull();
        assertThat(e.latency()).isEqualTo(Duration.ZERO);
        assertThat(e.attributes()).containsOnlyKeys("source");
    }

    @Test
    void pricedRowCarriesTheEmitterCostAndUnpricedRowCarriesNone() {
        CostEstimate cost = mapper.map(row(1, "chat", true)).orElseThrow().cost();
        assertThat(cost).isNotNull();
        assertThat(cost.status()).isEqualTo(CostEstimate.Status.ESTIMATED);
        assertThat(cost.currency()).isEqualTo("USD");
        assertThat(cost.total()).isEqualByComparingTo("0.0087");
        assertThat(cost.input()).isEqualByComparingTo("0.0036");
        assertThat(cost.output()).isEqualByComparingTo("0.0051");
        assertThat(cost.pricedAs()).isEqualTo("claude-sonnet-5");

        assertThat(mapper.map(row(2, "chat", false)).orElseThrow().cost()).isNull();
    }

    @Test
    void purposeIsUpperCasedClippedAndNeverBlank() {
        assertThat(mapper.map(row(1, "  job_fit_chat ", true)).orElseThrow().purpose()).isEqualTo("JOB_FIT_CHAT");
        assertThat(mapper.map(row(1, "x".repeat(80), true)).orElseThrow().purpose()).hasSize(64);
        assertThat(mapper.map(row(1, "   ", true)).orElseThrow().purpose()).isEqualTo("UNKNOWN");
        assertThat(mapper.map(row(1, null, true)).orElseThrow().purpose()).isEqualTo("UNKNOWN");
    }

    @Test
    void eventIdIsStablePerRowAcrossRunsAndDistinctAcrossRows() {
        UUID first = mapper.map(row(42, "chat", true)).orElseThrow().id();
        UUID again = new LlmUsageEventLedgerMapper().map(row(42, "chat", true)).orElseThrow().id();
        UUID other = mapper.map(row(43, "chat", true)).orElseThrow().id();

        assertThat(first).isEqualTo(again).isNotEqualTo(other);
        assertThat(first).isEqualTo(UUID.nameUUIDFromBytes(
                "interviewme:llm_usage_event:42".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void negativeCostThrowsIllegalArgumentSoTheExporterSkipsTheRow() {
        LlmUsageExportRow negative = new LlmUsageExportRow(5, AT, 7L, 1L, "PLATFORM_PROXY", "openai", "m", "chat",
                1, 1, 1, null, null, true,
                new BigDecimal("-1"), BigDecimal.ZERO, BigDecimal.ZERO, "m");
        // CostEstimate rejects negative amounts: the kit exporter treats the IllegalArgumentException as a skipped row.
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> mapper.map(negative))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
