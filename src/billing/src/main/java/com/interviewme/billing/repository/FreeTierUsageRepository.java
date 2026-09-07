package com.interviewme.billing.repository;

import com.interviewme.billing.model.FeatureType;
import com.interviewme.billing.model.FreeTierUsage;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface FreeTierUsageRepository extends JpaRepository<FreeTierUsage, Long> {

    Optional<FreeTierUsage> findByTenantIdAndFeatureTypeAndYearMonth(
            Long tenantId, FeatureType featureType, String yearMonth);

    /**
     * Atomically ensure the counter row exists. Concurrent first-time consumers
     * for the same (tenant, feature, month) used to both INSERT via find-or-create
     * and trip uq_free_tier_usage_tenant_feature_month -> duplicate-key 500 under
     * load (e.g. many people chatting the same demo profile). ON CONFLICT DO
     * NOTHING makes the insert idempotent. (Demo hardening 2026-06-25.)
     */
    @Modifying
    @Query(value = """
        INSERT INTO free_tier_usage (tenant_id, feature_type, usage_count, year_month, created_at, updated_at)
        VALUES (:tenantId, :featureType, 0, :yearMonth, NOW(), NOW())
        ON CONFLICT (tenant_id, feature_type, year_month) DO NOTHING
        """, nativeQuery = true)
    void ensureRow(@Param("tenantId") Long tenantId,
                   @Param("featureType") String featureType,
                   @Param("yearMonth") String yearMonth);

    /**
     * Atomically check-and-increment in one statement. Returns rows affected:
     * 1 = consumed, 0 = quota already at/over the limit. Eliminates the
     * read-modify-write lost-update race of the old save() path.
     */
    @Modifying
    @Query(value = """
        UPDATE free_tier_usage
        SET usage_count = usage_count + 1, updated_at = NOW()
        WHERE tenant_id = :tenantId AND feature_type = :featureType AND year_month = :yearMonth
          AND usage_count < :limit
        """, nativeQuery = true)
    int tryIncrement(@Param("tenantId") Long tenantId,
                     @Param("featureType") String featureType,
                     @Param("yearMonth") String yearMonth,
                     @Param("limit") int limit);
}
