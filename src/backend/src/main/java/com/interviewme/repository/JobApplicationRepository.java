package com.interviewme.repository;

import com.interviewme.model.ApplicationStatus;
import com.interviewme.model.JobApplication;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface JobApplicationRepository extends JpaRepository<JobApplication, Long> {

    Optional<JobApplication> findByChatSessionToken(UUID chatSessionToken);

    @Query("SELECT ja FROM JobApplication ja WHERE ja.candidateEmail = :email " +
           "AND ja.jobPostingId = :jobPostingId AND ja.deletedAt IS NULL")
    Optional<JobApplication> findByEmailAndJobPosting(
        @Param("email") String email,
        @Param("jobPostingId") Long jobPostingId);

    List<JobApplication> findByJobPostingIdAndDeletedAtIsNull(Long jobPostingId);

    Page<JobApplication> findByJobPostingIdAndTenantIdAndDeletedAtIsNull(Long jobPostingId, Long tenantId, Pageable pageable);

    Optional<JobApplication> findByIdAndTenantIdAndDeletedAtIsNull(Long id, Long tenantId);

    List<JobApplication> findByTenantIdAndStatusAndDeletedAtIsNull(Long tenantId, ApplicationStatus status);

    List<JobApplication> findByTenantIdAndDeletedAtIsNull(Long tenantId);

    long countByJobPostingIdAndDeletedAtIsNull(Long jobPostingId);

    /**
     * Wave 36 / job metrics — applications counted per job, excluding
     * WITHDRAWN (per spec) and soft-deleted rows. Tenant filter is
     * explicit so the optimizer baked it into the SQL.
     */
    @Query("SELECT COUNT(ja) FROM JobApplication ja " +
           "WHERE ja.jobPostingId = :jobPostingId " +
           "AND ja.tenantId = :tenantId " +
           "AND ja.deletedAt IS NULL " +
           "AND ja.status <> com.interviewme.model.ApplicationStatus.WITHDRAWN")
    long countActiveByJobAndTenant(
        @Param("jobPostingId") Long jobPostingId,
        @Param("tenantId") Long tenantId);
}
