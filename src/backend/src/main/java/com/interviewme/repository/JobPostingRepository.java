package com.interviewme.repository;

import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

@Repository
public interface JobPostingRepository extends JpaRepository<JobPosting, Long> {

    Optional<JobPosting> findBySlugAndDeletedAtIsNull(String slug);

    Optional<JobPosting> findBySlugAndStatusAndDeletedAtIsNull(String slug, JobPostingStatus status);

    Optional<JobPosting> findByIdAndTenantIdAndDeletedAtIsNull(Long id, Long tenantId);

    /** All live postings across tenants — used by the admin full reindex. */
    List<JobPosting> findByDeletedAtIsNull();

    List<JobPosting> findByTenantIdAndDeletedAtIsNullOrderByCreatedAtDesc(Long tenantId);

    Page<JobPosting> findByTenantIdAndDeletedAtIsNullOrderByCreatedAtDesc(Long tenantId, Pageable pageable);

    List<JobPosting> findByTenantIdAndStatusAndDeletedAtIsNullOrderByCreatedAtDesc(Long tenantId, JobPostingStatus status);

    List<JobPosting> findByCompanyIdAndDeletedAtIsNullOrderByCreatedAtDesc(Long companyId);

    List<JobPosting> findByCompanyIdAndStatusAndDeletedAtIsNullOrderByCreatedAtDesc(Long companyId, JobPostingStatus status);

    /** Wave 30 — global slug existence (legacy lookup, kept for back-compat). */
    boolean existsBySlugAndDeletedAtIsNull(String slug);

    /** Wave 30 — per-company slug uniqueness (matches uq_job_posting_company_slug_active). */
    boolean existsByCompanyIdAndSlugAndDeletedAtIsNull(Long companyId, String slug);

    /** Wave 30 — canonical lookup by (companySlug, jobSlug). */
    @Query("SELECT j FROM JobPosting j, Company c " +
           "WHERE j.companyId = c.id " +
           "AND c.slug = :companySlug " +
           "AND j.slug = :jobSlug " +
           "AND j.deletedAt IS NULL")
    Optional<JobPosting> findByCompanySlugAndJobSlug(@Param("companySlug") String companySlug,
                                                    @Param("jobSlug") String jobSlug);

    /** Wave 30 — companySlug-freeze guard: any non-deleted ACTIVE job. */
    boolean existsByCompanyIdAndStatusAndDeletedAtIsNull(Long companyId, JobPostingStatus status);

    /** Wave 30 — sitemap source. */
    List<JobPosting> findByStatusAndDeletedAtIsNullOrderByUpdatedAtDesc(JobPostingStatus status);

    /**
     * EXCEPTION TO MULTI-TENANT (Constitution Principle 18): public job
     * postings are globally readable by any authenticated candidate (the
     * exact same row is also served by {@code GET /api/public/jobs/{slug}}
     * to anonymous visitors). When a candidate from tenant A clicks
     * "Test fit" on a job from tenant B, the Hibernate {@code tenantFilter}
     * on the regular {@code findBySlugAndStatusAndDeletedAtIsNull} would
     * (correctly) hide tenant B's row from tenant A's session, breaking
     * the cross-tenant fit-from-profile feature.
     *
     * <p>This nativeQuery bypasses {@code tenantFilter} so the JobFit
     * service can resolve the JobPosting row before the chat session is
     * created with the JOB's tenantId (chat history therefore lives in
     * the recruiter's tenant, not the candidate's). Read-only access to
     * a public-by-design row — no PII leak.
     */
    @Query(value = "SELECT * FROM job_posting "
        + "WHERE slug = :slug AND status = :status AND deleted_at IS NULL "
        + "LIMIT 1",
        nativeQuery = true)
    Optional<JobPosting> findActiveBySlugAcrossTenants(@Param("slug") String slug,
                                                       @Param("status") String status);

    // ── Wave 33 / Spec 030 — Hiring Manager hooks ──────────────────────

    /**
     * Active jobs owned by a hiring manager — public HM page renders this
     * list as "Currently hiring for". Tenant-scoped for defense in depth.
     */
    List<JobPosting> findByHiringManagerIdAndTenantIdAndStatusAndDeletedAtIsNullOrderByCreatedAtDesc(
        Long hiringManagerId, Long tenantId, JobPostingStatus status);

    /**
     * Bulk-clear FK when a HM is soft-deleted so the public job page hides
     * the orphaned card immediately. Tenant-scoped to prevent cross-tenant
     * mutation. Returns the number of rows updated.
     */
    @Modifying
    @Query("UPDATE JobPosting j SET j.hiringManagerId = NULL, j.updatedAt = CURRENT_TIMESTAMP " +
           "WHERE j.hiringManagerId = :hiringManagerId AND j.tenantId = :tenantId")
    int clearHiringManagerForTenant(@Param("hiringManagerId") Long hiringManagerId,
                                    @Param("tenantId") Long tenantId);
}
