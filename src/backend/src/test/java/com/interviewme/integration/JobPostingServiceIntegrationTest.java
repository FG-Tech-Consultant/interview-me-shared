package com.interviewme.integration;

import org.junit.jupiter.api.Tag;
import com.interviewme.dto.job.CreateJobPostingRequest;
import com.interviewme.dto.job.JobPostingDto;
import com.interviewme.model.Company;
import com.interviewme.model.JobPosting;
import com.interviewme.model.Tenant;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.JobPostingRepository;
import com.interviewme.repository.TenantRepository;
import com.interviewme.service.JobPostingService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests for Wave 29 — slug constraint behavior.
 * Confirms partial-unique index allows reuse after soft-delete and still
 * rejects two ACTIVE job postings sharing the same slug.
 *
 * <p>Note: integration tests use Hibernate's {@code ddl-auto=create-drop}
 * (Liquibase is disabled — see application-integration.properties), so the
 * Liquibase migration {@code 20260506042548-job-posting-slug-partial-unique}
 * is NOT applied to the testcontainer DB. We replicate the migration's effect
 * here in {@code @BeforeAll} via raw SQL on the testcontainer connection so
 * the partial-unique semantics are exercised end-to-end.
 */
@Tag("docker")
class JobPostingServiceIntegrationTest extends AbstractIntegrationTest {

    @Autowired private JobPostingService jobPostingService;
    @Autowired private JobPostingRepository jobPostingRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private CompanyRepository companyRepository;
    @Autowired private DataSource dataSource;

    @PersistenceContext
    private EntityManager entityManager;

    private static final AtomicBoolean MIGRATION_APPLIED = new AtomicBoolean(false);

    private Long tenantId;
    private Long companyId;

    @BeforeEach
    void setUp() throws Exception {
        applyPartialUniqueMigrationOnce();

        Tenant tenant = new Tenant();
        tenant.setName("job-slug-tenant-" + System.nanoTime());
        tenant = tenantRepository.save(tenant);
        tenantId = tenant.getId();

        Company company = new Company();
        company.setTenantId(tenantId);
        company.setName("Acme " + System.nanoTime());
        company = companyRepository.save(company);
        companyId = company.getId();
    }

    private void applyPartialUniqueMigrationOnce() throws Exception {
        if (!MIGRATION_APPLIED.compareAndSet(false, true)) return;
        try (Connection conn = dataSource.getConnection();
             Statement stmt = conn.createStatement()) {
            // Drop Hibernate-generated unique constraint (mirrors changeset 20260506042548-1)
            stmt.execute("ALTER TABLE job_posting DROP CONSTRAINT IF EXISTS uk_job_posting_slug");
            stmt.execute("ALTER TABLE job_posting DROP CONSTRAINT IF EXISTS job_posting_slug_key");
            stmt.execute("DROP INDEX IF EXISTS job_posting_slug_key");
            stmt.execute("DROP INDEX IF EXISTS uk_job_posting_slug");
            // Create partial unique index (mirrors changeset 20260506042548-3, sans CONCURRENTLY since we're in a fresh DB)
            stmt.execute("CREATE UNIQUE INDEX IF NOT EXISTS uq_job_posting_slug_active ON job_posting (slug) WHERE deleted_at IS NULL");
        }
    }

    @Test
    void softDeleteThenRecreate_succeeds() {
        // AC-6: post a job, soft-delete it, post another with the same title -> succeeds and slug reused.
        String title = "Senior Backend Engineer Wave29 " + System.nanoTime();

        CreateJobPostingRequest req = new CreateJobPostingRequest(
            companyId, title, "Job description here", null, null,
            "Remote", "REMOTE", "competitive", "SENIOR", List.of(), List.of(),
            // Wave 31 — new optional structured fields
            null, null, null, null, null, null,
            // Spec 029 — Reverse Fit Score transparency fields (18 nulls)
            null, null, null, null,        // equity, signing
            null, null, null,              // regime
            null, null, null, null, null,  // culture
            null, null,                    // stack
            null, null, null, null,        // process
            // Spec 030 — Hiring Manager linkage (optional)
            null
        );

        JobPostingDto first = jobPostingService.createJobPosting(tenantId, companyId, req);
        assertThat(first.slug()).isNotBlank();
        String firstSlug = first.slug();

        // Soft-delete
        jobPostingService.deleteJobPosting(first.id(), tenantId);

        // Recreate with same title
        JobPostingDto second = jobPostingService.createJobPosting(tenantId, companyId, req);
        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(second.slug()).isEqualTo(firstSlug); // same slug reused
    }

    @Test
    @Transactional
    void twoActiveJobs_sameSlug_rejected() {
        // AC-7: attempt to insert two ACTIVE rows with identical slug raises a Postgres unique-violation.
        String slug = "manual-slug-" + System.nanoTime();

        JobPosting job1 = new JobPosting();
        job1.setTenantId(tenantId);
        job1.setCompanyId(companyId);
        job1.setTitle("Title One");
        job1.setSlug(slug);
        job1.setDescription("desc");
        job1.setStatus(com.interviewme.model.JobPostingStatus.ACTIVE);
        jobPostingRepository.save(job1);
        entityManager.flush();

        JobPosting job2 = new JobPosting();
        job2.setTenantId(tenantId);
        job2.setCompanyId(companyId);
        job2.setTitle("Title Two");
        job2.setSlug(slug);
        job2.setDescription("desc 2");
        job2.setStatus(com.interviewme.model.JobPostingStatus.ACTIVE);

        assertThatThrownBy(() -> {
            jobPostingRepository.save(job2);
            entityManager.flush();
        }).isInstanceOf(DataIntegrityViolationException.class);
    }
}
