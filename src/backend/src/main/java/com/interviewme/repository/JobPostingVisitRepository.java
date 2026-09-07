package com.interviewme.repository;

import com.interviewme.model.JobPostingVisit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * Wave 36 — visit log queries for the per-job metrics card. All
 * queries are tenant-scoped via parameter — the entity's
 * {@code @Filter(name="tenantFilter")} is intentionally NOT relied on
 * for these metric queries because the {@code COUNT} is the trust
 * boundary; we want the WHERE clause baked into the SQL the optimizer
 * sees.
 */
@Repository
public interface JobPostingVisitRepository extends JpaRepository<JobPostingVisit, Long> {

    Optional<JobPostingVisit> findByJobPostingIdAndSessionToken(Long jobPostingId, String sessionToken);

    @Query("SELECT COUNT(v) FROM JobPostingVisit v " +
           "WHERE v.jobPostingId = :jobPostingId AND v.tenantId = :tenantId")
    long countByJobAndTenant(
        @Param("jobPostingId") Long jobPostingId,
        @Param("tenantId") Long tenantId);

    @Query("SELECT MAX(v.createdAt) FROM JobPostingVisit v " +
           "WHERE v.jobPostingId = :jobPostingId AND v.tenantId = :tenantId")
    OffsetDateTime findLastVisitAt(
        @Param("jobPostingId") Long jobPostingId,
        @Param("tenantId") Long tenantId);
}
