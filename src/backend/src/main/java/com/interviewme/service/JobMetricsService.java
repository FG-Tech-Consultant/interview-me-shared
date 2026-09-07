package com.interviewme.service;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.interviewme.aichat.repository.ChatSessionRepository;
import com.interviewme.dto.job.JobMetricsResponse;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingVisit;
import com.interviewme.repository.JobApplicationRepository;
import com.interviewme.repository.JobPostingRepository;
import com.interviewme.repository.JobPostingVisitRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * Wave 36 — per-job engagement metrics service. Three rules to follow
 * carefully:
 *
 * <ol>
 *   <li><b>Multi-tenant gate (defense in depth)</b> — even though the
 *       controller already enforces {@code @PreAuthorize}, every read
 *       in this service explicitly compares {@code job.tenantId} to the
 *       caller's tenant and throws {@link AccessDeniedException} on
 *       mismatch. This is the pattern locked in {@code LeadsService} and
 *       quoted in {@code AGENTS.md} §"Multi-tenancy gate".</li>
 *   <li><b>Caffeine 30s TTL</b> — metrics queries are 3-COUNT
 *       aggregations; a busy admin reloading the list page should not
 *       hammer the DB. {@link #invalidate(Long)} is called by the
 *       {@code JobPostingService} update / delete paths.</li>
 *   <li><b>{@code recordVisit} is idempotent on (job, sessionToken)</b>
 *       — duplicate inserts inside the same browser session collapse
 *       to a single row via the partial-unique index. We catch
 *       {@link DataIntegrityViolationException} and treat it as
 *       success (no-op).</li>
 * </ol>
 */
@Service
@Slf4j
public class JobMetricsService {

    /** Min messages on a chat session to qualify as an "interview". */
    static final int MIN_INTERVIEW_MESSAGES = 2;

    private final JobPostingRepository jobPostingRepository;
    private final JobPostingVisitRepository visitRepository;
    private final ChatSessionRepository chatSessionRepository;
    private final JobApplicationRepository jobApplicationRepository;

    private final Cache<Long, JobMetricsResponse> cache;

    public JobMetricsService(
            JobPostingRepository jobPostingRepository,
            JobPostingVisitRepository visitRepository,
            ChatSessionRepository chatSessionRepository,
            JobApplicationRepository jobApplicationRepository) {
        this.jobPostingRepository = jobPostingRepository;
        this.visitRepository = visitRepository;
        this.chatSessionRepository = chatSessionRepository;
        this.jobApplicationRepository = jobApplicationRepository;
        this.cache = Caffeine.newBuilder()
            .maximumSize(5_000)
            .expireAfterWrite(Duration.ofSeconds(30))
            .recordStats()
            .build();
    }

    /**
     * Tenant-scoped metrics fetch. Throws 404 if the job is missing
     * OR belongs to another tenant — the surface response is identical
     * to "not found" by design (don't leak the existence of cross-tenant
     * IDs).
     */
    @Transactional(readOnly = true)
    public JobMetricsResponse getMetrics(Long jobId, Long tenantId) {
        // Defense in depth: explicit tenant check, even though the
        // controller already enforces COMPANY_ADMIN.
        JobPosting job = jobPostingRepository.findById(jobId)
            .filter(j -> j.getTenantId().equals(tenantId) && j.getDeletedAt() == null)
            .orElseThrow(() -> new EntityNotFoundException(
                "Job posting not found: " + jobId));

        JobMetricsResponse cached = cache.getIfPresent(jobId);
        if (cached != null) {
            return cached;
        }

        long visits = visitRepository.countByJobAndTenant(jobId, tenantId);
        long interviews = chatSessionRepository.countInterviewsByJobAndTenant(
            jobId, tenantId, MIN_INTERVIEW_MESSAGES);
        long applications = jobApplicationRepository.countActiveByJobAndTenant(
            jobId, tenantId);
        OffsetDateTime lastVisit = visitRepository.findLastVisitAt(jobId, tenantId);

        JobMetricsResponse response = new JobMetricsResponse(
            visits, interviews, applications, lastVisit);
        cache.put(jobId, response);

        log.debug("Job metrics tenantId={} jobId={} visits={} interviews={} apps={}",
            tenantId, jobId, visits, interviews, applications);
        return response;
    }

    /**
     * Idempotent visit recorder. Called by the public job page on mount;
     * dedupe is enforced by the unique index on (job_id, session_token).
     *
     * <p>Defensive about session_token length — clients may produce up to
     * UUID-length tokens; we cap at 100 to fit the column.
     */
    @Transactional
    public void recordVisit(Long jobId, Long tenantId, String sessionToken,
                            String ipAddress, String userAgent) {
        if (sessionToken == null || sessionToken.isBlank()) {
            log.debug("recordVisit skipped — empty sessionToken jobId={}", jobId);
            return;
        }
        String token = sessionToken.length() > 100 ? sessionToken.substring(0, 100) : sessionToken;

        // Fast path: already recorded this session — short-circuit before
        // we insert and trip the unique index.
        Optional<JobPostingVisit> existing =
            visitRepository.findByJobPostingIdAndSessionToken(jobId, token);
        if (existing.isPresent()) {
            return;
        }

        JobPostingVisit visit = new JobPostingVisit();
        visit.setJobPostingId(jobId);
        visit.setTenantId(tenantId);
        visit.setSessionToken(token);
        visit.setIpAddress(truncate(ipAddress, 50));
        visit.setUserAgent(truncate(userAgent, 500));
        try {
            visitRepository.save(visit);
            // Invalidate the cached metrics so the admin dashboard sees
            // the bump without waiting 30s.
            cache.invalidate(jobId);
        } catch (DataIntegrityViolationException dup) {
            // Race between two concurrent visits with the same session
            // token — the unique index already enforces dedupe; treat as
            // success (no-op).
            log.debug("recordVisit dedupe race — ignored jobId={} token={}",
                jobId, token);
        }
    }

    /** Invalidate cached metrics on job update / delete. */
    public void invalidate(Long jobId) {
        if (jobId != null) cache.invalidate(jobId);
    }

    private static String truncate(String value, int max) {
        if (value == null) return null;
        return value.length() > max ? value.substring(0, max) : value;
    }
}
