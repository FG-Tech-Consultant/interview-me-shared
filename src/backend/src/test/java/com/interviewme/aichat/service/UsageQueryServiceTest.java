package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.ByokBudgetProperties;
import com.interviewme.aichat.repository.LlmUsageEventRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Wave 39 — covers the BYOK-budget read path that gates
 * {@code ByokAwareLlmRouter.enforceByokBudget}.
 */
class UsageQueryServiceTest {

    private LlmUsageEventRepository repository;
    private ByokBudgetProperties props;
    private UsageQueryService service;

    @BeforeEach
    void setUp() {
        repository = mock(LlmUsageEventRepository.class);
        props = new ByokBudgetProperties();
        props.setMonthlyTokenCap(1_000_000L);
        service = new UsageQueryService(repository, props);
    }

    @Test
    void getMonthlyTokensForUser_nullUser_returnsZeroWithoutQuery() {
        long actual = service.getMonthlyTokensForUser(null);

        assertThat(actual).isZero();
        verifyNoInteractions(repository);
    }

    @Test
    void getMonthlyTokensForUser_returnsRepositorySum() {
        when(repository.sumTokensForUserSince(eq(42L), eq(LlmSource.BYOK_USER.name()), any()))
            .thenReturn(123_456L);

        long actual = service.getMonthlyTokensForUser(42L);

        assertThat(actual).isEqualTo(123_456L);
    }

    @Test
    void getMonthlyTokensForUser_filtersBySinceStartOfCurrentMonthUtc() {
        when(repository.sumTokensForUserSince(eq(7L), eq(LlmSource.BYOK_USER.name()), any()))
            .thenReturn(0L);

        service.getMonthlyTokensForUser(7L);

        OffsetDateTime since = UsageQueryService.startOfCurrentMonthUtc();
        verify(repository).sumTokensForUserSince(7L, "BYOK_USER", since);
        // Sanity-check the boundary: must be midnight UTC on the 1st of the current month.
        OffsetDateTime expected = OffsetDateTime.now(ZoneOffset.UTC)
            .truncatedTo(ChronoUnit.DAYS)
            .withDayOfMonth(1);
        assertThat(since).isEqualTo(expected);
    }

    @Test
    void getMonthlyPlatformTokensForUser_usesPlatformSource() {
        when(repository.sumTokensForUserSince(eq(99L), eq(LlmSource.PLATFORM_PROXY.name()), any()))
            .thenReturn(7_777L);

        long actual = service.getMonthlyPlatformTokensForUser(99L);

        assertThat(actual).isEqualTo(7_777L);
    }

    @Test
    void getMonthlyCap_returnsConfiguredValue() {
        assertThat(service.getMonthlyCap()).isEqualTo(1_000_000L);

        props.setMonthlyTokenCap(500_000L);
        assertThat(service.getMonthlyCap()).isEqualTo(500_000L);
    }
}
