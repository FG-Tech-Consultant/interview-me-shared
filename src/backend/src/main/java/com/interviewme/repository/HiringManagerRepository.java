package com.interviewme.repository;

import com.interviewme.model.HiringManager;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Wave 33 / Spec 030 — Hiring Manager profile repository.
 *
 * <p>Tenant filtering is enforced two ways:
 * <ul>
 *   <li>By Hibernate's {@code tenantFilter} on the entity for routine reads
 *       (admin list / by-id).</li>
 *   <li>By explicit {@code tenantId} parameter on the public-facing
 *       lookup, which deliberately bypasses the JPA filter so the public
 *       service can resolve a HM via the URL-derived tenant slug without
 *       needing the request thread to be tenant-attached.</li>
 * </ul>
 */
@Repository
public interface HiringManagerRepository extends JpaRepository<HiringManager, Long> {

    /** Admin path — used through {@code tenantFilter}. */
    Optional<HiringManager> findByIdAndDeletedAtIsNull(Long id);

    /** Public path — explicit tenantId, no JPA filter dependency. */
    Optional<HiringManager> findByTenantIdAndSlugAndDeletedAtIsNull(Long tenantId, String slug);

    /** Admin list — depends on tenantFilter being attached on the request thread. */
    List<HiringManager> findByDeletedAtIsNullOrderByNameAsc();

    /** Slug uniqueness check (per tenant, active rows). */
    boolean existsByTenantIdAndSlugAndDeletedAtIsNull(Long tenantId, String slug);

    /** Slug uniqueness check excluding a specific id (for updates). */
    boolean existsByTenantIdAndSlugAndDeletedAtIsNullAndIdNot(Long tenantId, String slug, Long id);
}
