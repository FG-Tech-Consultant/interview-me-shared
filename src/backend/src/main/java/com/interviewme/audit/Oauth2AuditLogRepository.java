package com.interviewme.audit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;

/**
 * Wave 28 / spec 020 (Phase 1) — repository for {@link Oauth2AuditLog}.
 *
 * <p>Tenant scoping is enforced at the repository layer via the
 * {@code :tenantId} parameter (no {@code findAll().filter()} — every
 * query path includes the tenant predicate so the
 * {@code idx_audit_tenant_request_at} index can be used).
 */
@Repository
public interface Oauth2AuditLogRepository extends JpaRepository<Oauth2AuditLog, Long> {

    /**
     * Tenant-scoped paginated query with optional filters. Uses the
     * {@code CAST(:param AS …) IS NULL OR column = :param} pattern so
     * PostgreSQL can infer the parameter type even when the binding is
     * null (otherwise PG raises "could not determine data type of
     * parameter $N"). PostgreSQL plans against
     * {@code idx_audit_tenant_request_at} regardless of which optional
     * filters are bound because the leading column predicate
     * {@code a.tenantId = :tenantId} is fully bound.
     */
    @Query("""
        SELECT a FROM Oauth2AuditLog a
        WHERE a.tenantId = :tenantId
          AND (CAST(:from AS timestamp) IS NULL OR a.requestAt >= :from)
          AND (CAST(:to AS timestamp) IS NULL OR a.requestAt < :to)
          AND (CAST(:path AS string) IS NULL OR a.path = :path)
        ORDER BY a.requestAt DESC
        """)
    Page<Oauth2AuditLog> findForTenant(
        @Param("tenantId") Long tenantId,
        @Param("from") OffsetDateTime from,
        @Param("to") OffsetDateTime to,
        @Param("path") String path,
        Pageable pageable);

    /**
     * Retention purge — deletes rows older than the cutoff globally.
     * Phase 1 uses a single global retention window (90 days, configured
     * via {@code interviewme.audit.retention-days}); Phase 2 wires
     * per-tenant overrides via {@code api_rate_limit_config}.
     */
    @Modifying
    @Query("DELETE FROM Oauth2AuditLog a WHERE a.requestAt < :cutoff")
    int deleteOlderThan(@Param("cutoff") OffsetDateTime cutoff);
}
