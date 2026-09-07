package com.interviewme.aichat.service;

import com.interviewme.aichat.config.TelemetryProperties;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.dto.telemetry.ConversationRow;
import com.interviewme.aichat.dto.telemetry.TelemetryFilter;
import com.interviewme.aichat.repository.LlmTelemetryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Spec 049 — covers the two policy decisions this service owns (who may see what,
 * and how far back), plus the backfill's idempotency contract. The SQL itself is
 * exercised against a real database by the E2E suite, not mocked here.
 */
class LlmTelemetryServiceTest {

    private LlmTelemetryRepository repository;
    private LlmPricingService pricingService;
    private TelemetryProperties properties;
    private LlmTelemetryService service;

    @BeforeEach
    void setUp() {
        repository = mock(LlmTelemetryRepository.class);
        pricingService = mock(LlmPricingService.class);
        properties = new TelemetryProperties();
        properties.setPlatformTenantId(1L); // arbitrary in tests; prod default is the 999999 "Admin" tenant
        service = new LlmTelemetryService(repository, pricingService, properties);
    }

    // ----- scope --------------------------------------------------------

    @Test
    void platformScope_grantedOnlyToThePlatformTenant() {
        assertThat(service.canUsePlatformScope(1L)).isTrue();
        assertThat(service.canUsePlatformScope(2L)).isFalse();
        assertThat(service.canUsePlatformScope(null)).isFalse();
    }

    @Test
    void resolveScope_downgradesInsteadOfRejecting() {
        // A non-platform admin asking for platform scope gets tenant scope back —
        // the dashboard stays usable and the echoed value tells them what they got.
        assertThat(service.resolveScope("platform", 2L)).isEqualTo(LlmTelemetryService.SCOPE_TENANT);
        assertThat(service.resolveScope("platform", 1L)).isEqualTo(LlmTelemetryService.SCOPE_PLATFORM);
        assertThat(service.resolveScope(null, 1L)).isEqualTo(LlmTelemetryService.SCOPE_TENANT);
        assertThat(service.resolveScope("tenant", 1L)).isEqualTo(LlmTelemetryService.SCOPE_TENANT);
    }

    @Test
    void buildFilter_tenantScopePinsTheTenantId() {
        TelemetryFilter filter = service.buildFilter(
            LlmTelemetryService.SCOPE_TENANT, 42L, 30, null, null, null);

        assertThat(filter.tenantId()).isEqualTo(42L);
        assertThat(filter.platformScope()).isFalse();
    }

    @Test
    void buildFilter_platformScopeDropsTheTenantPredicate() {
        TelemetryFilter filter = service.buildFilter(
            LlmTelemetryService.SCOPE_PLATFORM, 1L, 30, null, null, null);

        assertThat(filter.tenantId()).isNull();
        assertThat(filter.platformScope()).isTrue();
    }

    @Test
    void buildFilter_passesOptionalFiltersThrough() {
        TelemetryFilter filter = service.buildFilter(
            LlmTelemetryService.SCOPE_TENANT, 1L, 7, "PROFILE_CHAT", "claude-sonnet-5", "PROFILE");

        assertThat(filter.requestKind()).isEqualTo("PROFILE_CHAT");
        assertThat(filter.model()).isEqualTo("claude-sonnet-5");
        assertThat(filter.sessionKind()).isEqualTo("PROFILE");
    }

    // ----- period -------------------------------------------------------

    @Test
    void clampDays_appliesDefaultAndCeiling() {
        properties.setDefaultDays(30);
        properties.setMaxDays(365);

        assertThat(service.clampDays(0)).isEqualTo(30);
        assertThat(service.clampDays(-5)).isEqualTo(30);
        assertThat(service.clampDays(7)).isEqualTo(7);
        // One request must not be able to scan the whole table.
        assertThat(service.clampDays(100_000)).isEqualTo(365);
    }

    @Test
    void buildFilter_windowEndsNowAndStartsAtADayBoundary() {
        OffsetDateTime before = OffsetDateTime.now(ZoneOffset.UTC);

        TelemetryFilter filter = service.buildFilter(
            LlmTelemetryService.SCOPE_TENANT, 1L, 7, null, null, null);

        assertThat(filter.to()).isAfterOrEqualTo(before);
        assertThat(filter.from()).isEqualTo(filter.from().truncatedTo(ChronoUnit.DAYS));
        assertThat(ChronoUnit.DAYS.between(filter.from(), filter.to())).isBetween(6L, 7L);
    }

    // ----- backfill -----------------------------------------------------

    @Test
    void backfillCosts_pricesWhatItCanAndReportsWhatItCannot() {
        when(repository.unpricedBatch(eq(0L), anyInt())).thenReturn(List.of(
            new LlmTelemetryRepository.UnpricedRow(1L, "claude-sonnet-5", 100, 50),
            new LlmTelemetryRepository.UnpricedRow(2L, "mystery-model", 10, 5)));
        when(repository.unpricedBatch(eq(2L), anyInt())).thenReturn(List.of());

        when(pricingService.estimate(eq("claude-sonnet-5"), anyInt(), anyInt()))
            .thenReturn(new CostEstimate(new BigDecimal("0.0003"), new BigDecimal("0.00075"),
                new BigDecimal("0.00105"), "claude-sonnet-5", false));
        when(pricingService.estimate(eq("mystery-model"), anyInt(), anyInt()))
            .thenReturn(CostEstimate.unpriced("mystery-model"));

        LlmTelemetryService.BackfillResult result = service.backfillCosts();

        assertThat(result.scanned()).isEqualTo(2);
        assertThat(result.priced()).isEqualTo(1);
        assertThat(result.stillUnpriced()).isEqualTo(1);

        verify(repository).applyCost(eq(1L), any(), any(), any(), eq("claude-sonnet-5"));
        // The unpriceable row stays priced=false so a future run retries it once a
        // price entry exists — never written with a fabricated zero cost.
        verify(repository, never()).applyCost(eq(2L), any(), any(), any(), anyString());
    }

    @Test
    void backfillCosts_stopsImmediatelyWhenNothingIsUnpriced() {
        when(repository.unpricedBatch(anyLong(), anyInt())).thenReturn(List.of());

        LlmTelemetryService.BackfillResult result = service.backfillCosts();

        assertThat(result.scanned()).isZero();
        assertThat(result.priced()).isZero();
    }

    // ----- CSV ----------------------------------------------------------

    @Test
    void conversationsCsv_emitsHeaderAndDerivedPerQuestionColumns() {
        when(repository.conversations(any(), any(), anyInt(), anyInt())).thenReturn(List.of(
            new ConversationRow(10L, "PROFILE", 4, 6, 8_000, 2_000, 10_000,
                new BigDecimal("0.05000000"), null, null, "claude-sonnet-5, gpt-4o-mini")));

        String csv = service.conversationsCsv(
            new TelemetryFilter(1L, null, null, null, null, null), 100);

        String[] lines = csv.split("\n");
        assertThat(lines[0]).startsWith("session_id,session_kind,questions,events");
        assertThat(lines[1]).contains("10,PROFILE,4,6,8000,2000,10000");
        // 10000 tokens / 4 questions, 0.05 / 4 questions
        assertThat(lines[1]).contains(",2500,");
        assertThat(lines[1]).contains("0.01250000");
        // A model list contains commas, so it must be quoted or the CSV shifts columns.
        assertThat(lines[1]).contains("\"claude-sonnet-5, gpt-4o-mini\"");
    }
}
