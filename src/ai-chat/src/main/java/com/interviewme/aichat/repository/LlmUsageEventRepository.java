package com.interviewme.aichat.repository;

import com.interviewme.aichat.model.LlmUsageEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Aggregate-only access to {@code llm_usage_event}. Inserts come through
 * the standard {@link JpaRepository#save(Object)} surface; reads are SUM/
 * COUNT projections to avoid pulling row floods into memory.
 *
 * <p>Per Constitution rule "performance / no findAll().stream().filter()",
 * every aggregation method is a pre-shaped JPQL query with the WHERE
 * predicates pushed to the DB.
 */
public interface LlmUsageEventRepository extends JpaRepository<LlmUsageEvent, Long> {

    /**
     * Sum total_tokens for a user since {@code since}, optionally restricted to
     * a single source (PLATFORM_PROXY / BYOK). Returns 0 when no rows match.
     */
    @Query("""
        SELECT COALESCE(SUM(e.totalTokens), 0)
        FROM LlmUsageEvent e
        WHERE e.userId = :userId
          AND e.source = :source
          AND e.createdAt >= :since
        """)
    long sumTokensForUserSince(@Param("userId") Long userId,
                               @Param("source") String source,
                               @Param("since") OffsetDateTime since);

    /**
     * Per-request-kind rollup for a single user since {@code since}.
     * Result columns: requestKind (String), totalTokens (Long), eventCount (Long).
     */
    @Query("""
        SELECT e.requestKind AS requestKind,
               COALESCE(SUM(e.totalTokens), 0) AS totalTokens,
               COUNT(e) AS eventCount
        FROM LlmUsageEvent e
        WHERE e.userId = :userId
          AND e.createdAt >= :since
        GROUP BY e.requestKind
        ORDER BY SUM(e.totalTokens) DESC
        """)
    List<UsageByKindRow> sumByKindForUserSince(@Param("userId") Long userId,
                                               @Param("since") OffsetDateTime since);

    /**
     * Per-request-kind rollup for a tenant since {@code since}.
     */
    @Query("""
        SELECT e.requestKind AS requestKind,
               COALESCE(SUM(e.totalTokens), 0) AS totalTokens,
               COUNT(e) AS eventCount
        FROM LlmUsageEvent e
        WHERE e.tenantId = :tenantId
          AND e.createdAt >= :since
        GROUP BY e.requestKind
        ORDER BY SUM(e.totalTokens) DESC
        """)
    List<UsageByKindRow> sumByKindForTenantSince(@Param("tenantId") Long tenantId,
                                                 @Param("since") OffsetDateTime since);

    /**
     * Per-source rollup for a tenant since {@code since}.
     */
    @Query("""
        SELECT e.source AS source,
               COALESCE(SUM(e.totalTokens), 0) AS totalTokens,
               COUNT(e) AS eventCount
        FROM LlmUsageEvent e
        WHERE e.tenantId = :tenantId
          AND e.createdAt >= :since
        GROUP BY e.source
        ORDER BY SUM(e.totalTokens) DESC
        """)
    List<UsageBySourceRow> sumBySourceForTenantSince(@Param("tenantId") Long tenantId,
                                                     @Param("since") OffsetDateTime since);

    /**
     * Top-N users by total tokens consumed in a tenant since {@code since}.
     * Returns userId + total only (PII like email is joined in the service layer).
     */
    @Query("""
        SELECT e.userId AS userId,
               COALESCE(SUM(e.totalTokens), 0) AS totalTokens
        FROM LlmUsageEvent e
        WHERE e.tenantId = :tenantId
          AND e.userId IS NOT NULL
          AND e.createdAt >= :since
        GROUP BY e.userId
        ORDER BY SUM(e.totalTokens) DESC
        """)
    List<TopUserRow> topUsersForTenantSince(@Param("tenantId") Long tenantId,
                                            @Param("since") OffsetDateTime since);

    interface UsageByKindRow {
        String getRequestKind();
        Long getTotalTokens();
        Long getEventCount();
    }

    interface UsageBySourceRow {
        String getSource();
        Long getTotalTokens();
        Long getEventCount();
    }

    interface TopUserRow {
        Long getUserId();
        Long getTotalTokens();
    }
}
