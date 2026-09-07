package com.interviewme.aichat.service;

import com.interviewme.aichat.client.LlmSource;
import com.interviewme.aichat.config.ByokBudgetProperties;
import com.interviewme.aichat.repository.LlmUsageEventRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Wave 39 — read-side query helper around {@code llm_usage_event}. The router
 * uses this service to enforce the BYOK monthly cap; admin/user controllers
 * use it for the {@code /api/me/usage} and {@code /api/admin/usage} rollups.
 *
 * <p>All aggregations are pushed to the DB via SUM/COUNT JPQL queries — no
 * row-by-row pulls into application memory.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class UsageQueryService {

    private final LlmUsageEventRepository repository;
    private final ByokBudgetProperties byokBudgetProperties;

    /**
     * UTC start of the current calendar month — matches the spec's
     * {@code date_trunc('month', NOW())} semantics.
     */
    public static OffsetDateTime startOfCurrentMonthUtc() {
        return OffsetDateTime.now(ZoneOffset.UTC)
            .truncatedTo(ChronoUnit.DAYS)
            .withDayOfMonth(1);
    }

    /**
     * Total BYOK tokens consumed by {@code userId} since the start of the
     * current month (UTC). Used to enforce the BYOK monthly cap.
     */
    @Transactional(readOnly = true)
    public long getMonthlyTokensForUser(Long userId) {
        if (userId == null) return 0L;
        return repository.sumTokensForUserSince(
            userId, LlmSource.BYOK_USER.name(), startOfCurrentMonthUtc());
    }

    /**
     * Same as {@link #getMonthlyTokensForUser(Long)} but for the platform-paid
     * path (PLATFORM_PROXY). Currently informational — no platform cap is enforced.
     */
    @Transactional(readOnly = true)
    public long getMonthlyPlatformTokensForUser(Long userId) {
        if (userId == null) return 0L;
        return repository.sumTokensForUserSince(
            userId, LlmSource.PLATFORM_PROXY.name(), startOfCurrentMonthUtc());
    }

    @Transactional(readOnly = true)
    public long getMonthlyCap() {
        return byokBudgetProperties.getMonthlyTokenCap();
    }

    @Transactional(readOnly = true)
    public List<LlmUsageEventRepository.UsageByKindRow> getMonthlyByKindForUser(Long userId) {
        if (userId == null) return List.of();
        return repository.sumByKindForUserSince(userId, startOfCurrentMonthUtc());
    }

    @Transactional(readOnly = true)
    public List<LlmUsageEventRepository.UsageByKindRow> getMonthlyByKindForTenant(Long tenantId) {
        if (tenantId == null) return List.of();
        return repository.sumByKindForTenantSince(tenantId, startOfCurrentMonthUtc());
    }

    @Transactional(readOnly = true)
    public List<LlmUsageEventRepository.UsageBySourceRow> getMonthlyBySourceForTenant(Long tenantId) {
        if (tenantId == null) return List.of();
        return repository.sumBySourceForTenantSince(tenantId, startOfCurrentMonthUtc());
    }

    @Transactional(readOnly = true)
    public List<LlmUsageEventRepository.TopUserRow> getMonthlyTopUsersForTenant(Long tenantId) {
        if (tenantId == null) return List.of();
        return repository.topUsersForTenantSince(tenantId, startOfCurrentMonthUtc());
    }
}
