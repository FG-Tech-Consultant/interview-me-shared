package com.interviewme.service;

import com.interviewme.common.util.TenantContext;
import com.interviewme.dto.hiringmanager.HiringManagerPreview;
import com.interviewme.dto.job.*;
import com.interviewme.event.ContentChangedEventListener;
import com.interviewme.job.url.service.SlugHistoryService;
import com.interviewme.model.HiringManager;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import com.interviewme.repository.HiringManagerRepository;
import com.interviewme.repository.JobApplicationRepository;
import com.interviewme.repository.JobPostingRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Slf4j
public class JobPostingService {

    private static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9](-?[a-z0-9])*$");
    private static final int MAX_SLUG_LEN = 100;

    private final JobPostingRepository jobPostingRepository;
    private final JobApplicationRepository jobApplicationRepository;
    private final SlugHistoryService slugHistoryService;
    private final HiringManagerRepository hiringManagerRepository;
    /**
     * Wave 36 — invalidate cached metrics on update / delete so the
     * COMPANY_ADMIN dashboard sees post-edit numbers without waiting
     * for the 30s TTL. Optional dep so existing test scaffolds that
     * autowire this service piecewise don't break.
     */
    private final JobMetricsService jobMetricsService;
    /**
     * v1.63.0 — index/refresh/purge the job posting in the RAG store
     * (ContentType.JOB_POSTING, separate scope) on every create/update/delete.
     * Optional dep (null-guarded) so piecewise test scaffolds keep compiling.
     */
    private final ContentChangedEventListener contentChangedEventListener;

    @Transactional
    public JobPostingDto createJobPosting(Long tenantId, Long companyId, CreateJobPostingRequest request) {
        // Wave 30 — slug now per-company unique. companyId may be null on the
        // legacy first-party path; we pass it through as the per-company key
        // (null companyId → effectively global, which existsByCompanyIdAndSlug
        // treats as a single bucket).
        String slug = generateSlug(request.title(), companyId);

        JobPosting job = new JobPosting();
        job.setTenantId(tenantId);
        job.setCompanyId(companyId);
        job.setTitle(request.title());
        job.setSlug(slug);
        job.setDescription(request.description());
        job.setRequirements(request.requirements());
        job.setBenefits(request.benefits());
        job.setLocation(request.location());
        job.setWorkModel(request.workModel());
        job.setExperienceLevel(request.experienceLevel());
        job.setStatus(JobPostingStatus.ACTIVE);
        job.setRequiredSkills(request.requiredSkills());
        job.setNiceToHaveSkills(request.niceToHaveSkills());
        // Wave 31 — structured wizard fields. Derive salary_range when the
        // structured triple is present so legacy public-page templates that
        // render `salaryRange` keep working.
        job.setRoleFamily(request.roleFamily());
        job.setSeniority(request.seniority());
        job.setSalaryCurrency(request.salaryCurrency());
        job.setSalaryMin(request.salaryMin());
        job.setSalaryMax(request.salaryMax());
        if (request.salaryPublish() != null) {
            job.setSalaryPublish(request.salaryPublish());
        }
        if (request.salaryRange() != null) {
            job.setSalaryRange(request.salaryRange());
        } else {
            job.setSalaryRange(formatSalaryRange(
                request.salaryMin(), request.salaryMax(), request.salaryCurrency()));
        }
        // Spec 029 (Wave 32) — Reverse Fit Score transparency fields.
        // All optional; copy as-is (entity columns are nullable).
        job.setEquityPctMin(request.equityPctMin());
        job.setEquityPctMax(request.equityPctMax());
        job.setSigningBonusDisclosed(request.signingBonusDisclosed());
        job.setSigningBonusAmount(request.signingBonusAmount());
        job.setWorkRegime(request.workRegime());
        job.setTimezoneOverlapHours(request.timezoneOverlapHours());
        job.setTravelPercent(request.travelPercent());
        job.setTeamSize(request.teamSize());
        job.setAsyncSync(request.asyncSync());
        job.setOncallExpectation(request.oncallExpectation());
        job.setEngPmRatio(request.engPmRatio());
        job.setEngProductRatio(request.engProductRatio());
        job.setPrimaryStack(request.primaryStack());
        job.setSecondaryStack(request.secondaryStack());
        job.setInterviewStagesCount(request.interviewStagesCount());
        job.setInterviewTotalHoursEstimate(request.interviewTotalHoursEstimate());
        job.setTakehome(request.takehome());
        job.setTakehomeHours(request.takehomeHours());

        // Spec 030 / Wave 33 — HM linkage. Service-layer cross-tenant check.
        if (request.hiringManagerId() != null && request.hiringManagerId() > 0) {
            job.setHiringManagerId(resolveHmIdSameTenant(request.hiringManagerId(), tenantId));
        }

        job = jobPostingRepository.save(job);
        log.info("Created job posting id={} slug={} tenantId={} companyId={} hmId={}",
            job.getId(), slug, tenantId, companyId, job.getHiringManagerId());

        reindexJobPostingQuietly(job);
        return toDtoWithHm(job);
    }

    @Transactional(readOnly = true)
    public List<JobPostingDto> listByCompany(Long companyId) {
        return jobPostingRepository.findByCompanyIdAndDeletedAtIsNullOrderByCreatedAtDesc(companyId)
            .stream().map(JobPostingService::toDto).toList();
    }

    @Transactional(readOnly = true)
    public List<JobPostingDto> listByTenant(Long tenantId) {
        return jobPostingRepository.findByTenantIdAndDeletedAtIsNullOrderByCreatedAtDesc(tenantId)
            .stream().map(JobPostingService::toDto).toList();
    }

    @Transactional(readOnly = true)
    public JobPostingDto getById(Long id, Long tenantId) {
        JobPosting job = jobPostingRepository.findById(id)
            .filter(j -> j.getTenantId().equals(tenantId) && j.getDeletedAt() == null)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + id));
        return toDtoWithHm(job);
    }

    @Transactional
    public JobPostingDto updateJobPosting(Long id, Long tenantId, UpdateJobPostingRequest request) {
        JobPosting job = jobPostingRepository.findById(id)
            .filter(j -> j.getTenantId().equals(tenantId) && j.getDeletedAt() == null)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + id));

        if (request.title() != null) job.setTitle(request.title());
        if (request.description() != null) job.setDescription(request.description());
        if (request.requirements() != null) job.setRequirements(request.requirements());
        if (request.benefits() != null) job.setBenefits(request.benefits());
        if (request.location() != null) job.setLocation(request.location());
        if (request.workModel() != null) job.setWorkModel(request.workModel());
        if (request.salaryRange() != null) job.setSalaryRange(request.salaryRange());
        if (request.experienceLevel() != null) job.setExperienceLevel(request.experienceLevel());
        if (request.status() != null) job.setStatus(JobPostingStatus.valueOf(request.status()));
        if (request.requiredSkills() != null) job.setRequiredSkills(request.requiredSkills());
        if (request.niceToHaveSkills() != null) job.setNiceToHaveSkills(request.niceToHaveSkills());
        // Wave 31 — structured wizard fields.
        if (request.roleFamily() != null) job.setRoleFamily(request.roleFamily());
        if (request.seniority() != null) job.setSeniority(request.seniority());
        if (request.salaryCurrency() != null) job.setSalaryCurrency(request.salaryCurrency());
        if (request.salaryMin() != null) job.setSalaryMin(request.salaryMin());
        if (request.salaryMax() != null) job.setSalaryMax(request.salaryMax());
        if (request.salaryPublish() != null) job.setSalaryPublish(request.salaryPublish());
        // Recompute legacy salary_range when structured triple changed and caller
        // didn't override it explicitly.
        if (request.salaryRange() == null
                && request.salaryMin() != null && request.salaryMax() != null
                && request.salaryCurrency() != null) {
            job.setSalaryRange(formatSalaryRange(
                request.salaryMin(), request.salaryMax(), request.salaryCurrency()));
        }
        // Spec 029 (Wave 32) — Reverse Fit Score transparency fields. Null on
        // the request means "no change" (preserve existing value); a non-null
        // value (including explicit defaults like Boolean.FALSE for
        // takehome=false) overwrites. Lists are replaced wholesale.
        if (request.equityPctMin() != null) job.setEquityPctMin(request.equityPctMin());
        if (request.equityPctMax() != null) job.setEquityPctMax(request.equityPctMax());
        if (request.signingBonusDisclosed() != null) job.setSigningBonusDisclosed(request.signingBonusDisclosed());
        if (request.signingBonusAmount() != null) job.setSigningBonusAmount(request.signingBonusAmount());
        if (request.workRegime() != null) job.setWorkRegime(request.workRegime());
        if (request.timezoneOverlapHours() != null) job.setTimezoneOverlapHours(request.timezoneOverlapHours());
        if (request.travelPercent() != null) job.setTravelPercent(request.travelPercent());
        if (request.teamSize() != null) job.setTeamSize(request.teamSize());
        if (request.asyncSync() != null) job.setAsyncSync(request.asyncSync());
        if (request.oncallExpectation() != null) job.setOncallExpectation(request.oncallExpectation());
        if (request.engPmRatio() != null) job.setEngPmRatio(request.engPmRatio());
        if (request.engProductRatio() != null) job.setEngProductRatio(request.engProductRatio());
        if (request.primaryStack() != null) job.setPrimaryStack(request.primaryStack());
        if (request.secondaryStack() != null) job.setSecondaryStack(request.secondaryStack());
        if (request.interviewStagesCount() != null) job.setInterviewStagesCount(request.interviewStagesCount());
        if (request.interviewTotalHoursEstimate() != null) job.setInterviewTotalHoursEstimate(request.interviewTotalHoursEstimate());
        if (request.takehome() != null) job.setTakehome(request.takehome());
        if (request.takehomeHours() != null) job.setTakehomeHours(request.takehomeHours());

        // Spec 030 / Wave 33 — HM link/unlink.
        // Sentinel: null = no change; 0L = explicit unlink; >0 = link to that HM.
        if (request.hiringManagerId() != null) {
            if (request.hiringManagerId() == 0L) {
                job.setHiringManagerId(null);
            } else {
                job.setHiringManagerId(
                    resolveHmIdSameTenant(request.hiringManagerId(), tenantId));
            }
        }

        job = jobPostingRepository.save(job);
        log.info("Updated job posting id={} tenantId={} hmId={}",
            id, tenantId, job.getHiringManagerId());

        // Wave 36 — drop the cached metrics row so the next admin fetch
        // recomputes against fresh DB state.
        if (jobMetricsService != null) jobMetricsService.invalidate(id);

        // v1.63.0 — refresh (or purge, when paused/closed) the RAG index entry.
        reindexJobPostingQuietly(job);

        return toDtoWithHm(job);
    }

    /**
     * Spec 030 — resolve a HM id ensuring it belongs to {@code tenantId}
     * and is not soft-deleted. Cross-tenant or missing → 400 (we don't
     * leak HM existence in another tenant).
     */
    private Long resolveHmIdSameTenant(Long hmId, Long tenantId) {
        HiringManager hm = hiringManagerRepository.findByIdAndDeletedAtIsNull(hmId)
            .orElseThrow(() -> new IllegalArgumentException(
                "Hiring manager not found: " + hmId));
        if (!tenantId.equals(hm.getTenantId())) {
            throw new IllegalArgumentException("Hiring manager not found: " + hmId);
        }
        return hm.getId();
    }

    /**
     * Spec 030 — round-trip DTO including the hiring-manager preview.
     * Used by create/update/getById where the freshly persisted (or
     * fetched) job's linked HM must surface back to the admin form.
     */
    private JobPostingDto toDtoWithHm(JobPosting job) {
        JobPostingDto base = toDto(job);
        if (job.getHiringManagerId() == null) return base;
        HiringManagerPreview preview = hiringManagerRepository
            .findByIdAndDeletedAtIsNull(job.getHiringManagerId())
            .filter(hm -> job.getTenantId().equals(hm.getTenantId()))
            .map(hm -> new HiringManagerPreview(
                hm.getId(), hm.getSlug(), hm.getName(), hm.getPhotoUrl(), hm.getRole()))
            .orElse(null);
        if (preview == null) return base;
        return new JobPostingDto(
            base.id(), base.title(), base.slug(), base.description(),
            base.requirements(), base.benefits(), base.location(),
            base.workModel(), base.salaryRange(), base.experienceLevel(),
            base.status(), base.requiredSkills(), base.niceToHaveSkills(),
            base.createdAt(), base.companySlug(), base.companyName(),
            base.companyBrandColor(), base.companyAgentName(),
            base.companyLogoUrl(), base.companyTagline(), base.companyHeroImageUrl(),
            base.equityPctMin(), base.equityPctMax(),
            base.signingBonusDisclosed(), base.signingBonusAmount(),
            base.workRegime(), base.timezoneOverlapHours(), base.travelPercent(),
            base.teamSize(), base.asyncSync(), base.oncallExpectation(),
            base.engPmRatio(), base.engProductRatio(),
            base.primaryStack(), base.secondaryStack(),
            base.interviewStagesCount(), base.interviewTotalHoursEstimate(),
            base.takehome(), base.takehomeHours(),
            base.transparencyBadge(),
            preview
        );
    }

    @Transactional
    public void deleteJobPosting(Long id, Long tenantId) {
        JobPosting job = jobPostingRepository.findById(id)
            .filter(j -> j.getTenantId().equals(tenantId) && j.getDeletedAt() == null)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + id));

        job.setDeletedAt(OffsetDateTime.now());
        job.setStatus(JobPostingStatus.CLOSED);
        jobPostingRepository.save(job);
        log.info("Deleted (soft) job posting id={} tenantId={}", id, tenantId);

        // Wave 36 — invalidate cached metrics. Subsequent admin reads
        // will 404 (filter on deletedAt), no stale rows leaked.
        if (jobMetricsService != null) jobMetricsService.invalidate(id);

        // v1.63.0 — purge the RAG index entry (soft-deleted → not indexable).
        reindexJobPostingQuietly(job);
    }

    /**
     * Best-effort RAG (re)index of a job posting. Null-guarded (optional dep)
     * and exception-swallowing on purpose: a hiccup in embedding/chunking must
     * never roll back the job save or surface as an HTTP 500 (same lesson as
     * the 2026-06-25 profile-save rollback incident).
     */
    private void reindexJobPostingQuietly(JobPosting job) {
        if (contentChangedEventListener == null) return;
        try {
            contentChangedEventListener.onJobPostingChanged(job);
        } catch (Exception e) {
            log.warn("Job-posting reindex failed for id={}: {}", job.getId(), e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public JobPostingDto getByIdWithStats(Long id, Long tenantId) {
        JobPosting job = jobPostingRepository.findById(id)
            .filter(j -> j.getTenantId().equals(tenantId) && j.getDeletedAt() == null)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + id));

        long applicationCount = jobApplicationRepository.countByJobPostingIdAndDeletedAtIsNull(id);

        return new JobPostingDto(
            job.getId(), job.getTitle(), job.getSlug(), job.getDescription(),
            job.getRequirements(), job.getBenefits(), job.getLocation(),
            job.getWorkModel(), job.getSalaryRange(), job.getExperienceLevel(),
            job.getStatus().name(), job.getRequiredSkills(), job.getNiceToHaveSkills(),
            job.getCreatedAt()
        );
    }

    /**
     * Wave 30 — slug availability check used by JobEditor real-time
     * validation. Returns {available, suggested} where suggested is a
     * collision-free numeric variant when the requested slug is taken.
     */
    @Transactional(readOnly = true)
    public SlugCheckResult checkSlugAvailability(String slug, Long companyId, Long excludeJobId) {
        if (!isValidSlug(slug)) {
            return new SlugCheckResult(false, null);
        }
        boolean taken = jobPostingRepository.existsByCompanyIdAndSlugAndDeletedAtIsNull(companyId, slug);
        if (!taken) return new SlugCheckResult(true, null);
        if (excludeJobId != null) {
            // The collision is allowed if it is the same job being edited.
            Optional<JobPosting> owner = jobPostingRepository.findById(excludeJobId);
            if (owner.isPresent() && slug.equals(owner.get().getSlug())) {
                return new SlugCheckResult(true, null);
            }
        }
        // Suggest -2..-9 numeric variant.
        for (int i = 2; i <= 9; i++) {
            String candidate = slug + "-" + i;
            if (!jobPostingRepository.existsByCompanyIdAndSlugAndDeletedAtIsNull(companyId, candidate)) {
                return new SlugCheckResult(false, candidate);
            }
        }
        return new SlugCheckResult(false, slug + "-" + UUID.randomUUID().toString().substring(0, 4));
    }

    /**
     * Wave 30 — rename a job's slug. Records the previous slug in
     * slug_history (30-day TTL alias). Tenant-gated per AGENTS.md
     * defense-in-depth rule.
     */
    @Transactional
    public JobPostingDto changeSlug(Long jobId, Long tenantId, String newSlug) {
        JobPosting job = jobPostingRepository.findById(jobId)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + jobId));
        if (!job.getTenantId().equals(tenantId)) {
            throw new AccessDeniedException("Cross-tenant slug change rejected");
        }
        if (job.getDeletedAt() != null) {
            throw new EntityNotFoundException("Job posting deleted: " + jobId);
        }
        if (!isValidSlug(newSlug)) {
            throw new IllegalArgumentException(
                "Slug must match ^[a-z0-9](-?[a-z0-9])*$ and be ≤ " + MAX_SLUG_LEN + " chars");
        }
        if (newSlug.equals(job.getSlug())) {
            return toDto(job);
        }
        if (jobPostingRepository.existsByCompanyIdAndSlugAndDeletedAtIsNull(job.getCompanyId(), newSlug)) {
            throw new SlugTakenException(newSlug);
        }

        String oldSlug = job.getSlug();
        job.setSlug(newSlug);
        job = jobPostingRepository.save(job);
        slugHistoryService.recordSlugChange(jobId, oldSlug);
        log.info("Renamed job slug id={} oldSlug={} newSlug={} tenantId={}",
            jobId, oldSlug, newSlug, tenantId);

        return toDto(job);
    }

    /** Wave 30 — canonical lookup by (companySlug, jobSlug). */
    @Transactional(readOnly = true)
    public Optional<JobPosting> findByCompanySlugAndJobSlug(String companySlug, String jobSlug) {
        return jobPostingRepository.findByCompanySlugAndJobSlug(companySlug, jobSlug);
    }

    /**
     * Wave 30 — legacy single-segment lookup. Tries the live job table
     * first (covers jobs not yet renamed since Wave 30 shipped) then the
     * slug_history alias table (covers jobs renamed within 30d TTL).
     */
    @Transactional(readOnly = true)
    public Optional<JobPosting> findByLegacySlug(String slug) {
        Optional<JobPosting> direct = jobPostingRepository.findBySlugAndDeletedAtIsNull(slug);
        if (direct.isPresent()) return direct;
        return slugHistoryService.findActiveAlias(slug);
    }

    /**
     * Wave 31 — derive legacy {@code salary_range} VARCHAR(100) from the
     * structured {@code salary_min/max/currency} triple. Public job pages
     * still render {@code salaryRange} directly today; keeping it
     * populated avoids a templates migration. Returns {@code null} when
     * the triple is incomplete (caller should fall back to whatever the
     * recruiter typed in the legacy free-text field).
     */
    static String formatSalaryRange(Integer min, Integer max, String currency) {
        if (min == null || max == null || currency == null || currency.isBlank()) return null;
        return String.format(Locale.ROOT, "%s %,d – %,d / month",
            currency.toUpperCase(Locale.ROOT), min, max);
    }

    public static boolean isValidSlug(String slug) {
        if (slug == null || slug.isBlank() || slug.length() > MAX_SLUG_LEN) return false;
        return SLUG_PATTERN.matcher(slug).matches();
    }

    String generateSlug(String title, Long companyId) {
        String base = title.toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9\\s-]", "")
            .replaceAll("\\s+", "-")
            .replaceAll("-+", "-")
            .replaceAll("^-|-$", "");

        if (base.length() > 80) base = base.substring(0, 80);

        String slug = base;
        int attempt = 0;
        while (jobPostingRepository.existsByCompanyIdAndSlugAndDeletedAtIsNull(companyId, slug)) {
            attempt++;
            slug = base + "-" + UUID.randomUUID().toString().substring(0, 6);
            if (attempt > 10) break;
        }
        return slug;
    }

    /** Legacy global generateSlug — preserved for callers that still need it. */
    String generateSlug(String title) {
        return generateSlug(title, null);
    }

    public static JobPostingDto toDto(JobPosting job) {
        // Spec 029 (Wave 32) — emit the 18 reverse-fit fields back to the
        // admin form so a save-then-reload round-trips cleanly. Company
        // display fields are filled by the public-facing toDto in
        // PublicJobFitController; here on the admin path they stay null.
        return new JobPostingDto(
            job.getId(), job.getTitle(), job.getSlug(), job.getDescription(),
            job.getRequirements(), job.getBenefits(), job.getLocation(),
            job.getWorkModel(), job.getSalaryRange(), job.getExperienceLevel(),
            job.getStatus().name(), job.getRequiredSkills(), job.getNiceToHaveSkills(),
            job.getCreatedAt(),
            null, null, null, null, null, null, null,
            job.getEquityPctMin(), job.getEquityPctMax(),
            job.getSigningBonusDisclosed(), job.getSigningBonusAmount(),
            job.getWorkRegime(), job.getTimezoneOverlapHours(), job.getTravelPercent(),
            job.getTeamSize(), job.getAsyncSync(), job.getOncallExpectation(),
            job.getEngPmRatio(), job.getEngProductRatio(),
            job.getPrimaryStack(), job.getSecondaryStack(),
            job.getInterviewStagesCount(), job.getInterviewTotalHoursEstimate(),
            job.getTakehome(), job.getTakehomeHours()
        );
    }

    public record SlugCheckResult(boolean available, String suggested) {}

    /** Slug already taken in the same company — controller maps to 409. */
    public static class SlugTakenException extends RuntimeException {
        public SlugTakenException(String slug) { super("Slug already taken: " + slug); }
    }
}
