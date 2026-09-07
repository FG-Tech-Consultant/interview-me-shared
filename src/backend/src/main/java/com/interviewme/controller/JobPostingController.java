package com.interviewme.controller;

import com.interviewme.aichat.resilience.LlmResilience;
import com.interviewme.aichat.resilience.LlmResilienceMode;
import com.interviewme.dto.job.*;
import com.interviewme.model.Company;
import com.interviewme.model.JobPosting;
import com.interviewme.model.User;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.service.JobMetricsService;
import com.interviewme.service.JobPostingAiService;
import com.interviewme.service.JobPostingService;
import com.interviewme.service.JobPostingService.SlugCheckResult;
import com.interviewme.service.JobPostingService.SlugTakenException;
import com.interviewme.service.JobTransparencyService;
import com.interviewme.service.LinkedInPostDraftService;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/jobs")
@RequiredArgsConstructor
@Slf4j
public class JobPostingController {

    private final JobPostingService jobPostingService;
    private final JobPostingAiService jobPostingAiService;
    private final CompanyRepository companyRepository;
    private final JobTransparencyService jobTransparencyService;
    private final LinkedInPostDraftService linkedInPostDraftService;
    private final JobMetricsService jobMetricsService;

    @PostMapping
    @Transactional
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<JobPostingDto> create(
            Authentication authentication,
            @Valid @RequestBody CreateJobPostingRequest request) {
        User user = (User) authentication.getPrincipal();
        // Wave 21 fix only patched Public API path; first-party controller still
        // passed null — this was the bug behind missing companySlug/brandColor/
        // agentName on /jobs/:slug pages. Now resolves company from tenant.
        Long companyId = companyRepository.findByTenantId(user.getTenantId())
            .map(Company::getId)
            .orElseThrow(() -> new EntityNotFoundException(
                "Company not found for tenant " + user.getTenantId()));
        JobPostingDto dto = jobPostingService.createJobPosting(
            user.getTenantId(), companyId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @GetMapping
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<List<JobPostingDto>> list(Authentication authentication) {
        User user = (User) authentication.getPrincipal();
        List<JobPostingDto> jobs = jobPostingService.listByTenant(user.getTenantId());
        return ResponseEntity.ok(jobs);
    }

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<JobPostingDto> getById(
            Authentication authentication,
            @PathVariable Long id) {
        User user = (User) authentication.getPrincipal();
        JobPostingDto dto = jobPostingService.getById(id, user.getTenantId());
        return ResponseEntity.ok(dto);
    }

    @PutMapping("/{id}")
    @Transactional
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<JobPostingDto> update(
            Authentication authentication,
            @PathVariable Long id,
            @Valid @RequestBody UpdateJobPostingRequest request) {
        User user = (User) authentication.getPrincipal();
        JobPostingDto dto = jobPostingService.updateJobPosting(id, user.getTenantId(), request);
        return ResponseEntity.ok(dto);
    }

    @DeleteMapping("/{id}")
    @Transactional
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<Void> delete(
            Authentication authentication,
            @PathVariable Long id) {
        User user = (User) authentication.getPrincipal();
        jobPostingService.deleteJobPosting(id, user.getTenantId());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/ai/generate-description")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    @LlmResilience(value = LlmResilienceMode.GRACEFUL_FALLBACK,
        rationale = "wizard must complete; admin can write manually")
    public ResponseEntity<AiJobDescriptionResponse> generateDescription(
            Authentication authentication,
            @Valid @RequestBody AiJobDescriptionRequest request) {
        User user = (User) authentication.getPrincipal();
        AiJobDescriptionResponse response = jobPostingAiService.generateJobDescription(
            user.getTenantId(), user.getId(), request);
        return ResponseEntity.ok(response);
    }

    /**
     * Wave 36 / Spec 034 — generate a LinkedIn post draft for a published job.
     * Recruiter passes contactEmail + jobUrl + tone/length/language. Costs
     * {@code billing.costs.LINKEDIN_POST_DRAFT} coins (default 2). Returns the
     * draft text + tokens used + LLM source.
     */
    @PostMapping("/{id}/ai/linkedin-post-draft")
    @Transactional
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    @LlmResilience(value = LlmResilienceMode.BUBBLE_503, retryAfterSeconds = 30,
        rationale = "optional draft; coins refund handles failure")
    public ResponseEntity<LinkedInPostDraftResponse> generateLinkedInPostDraft(
            Authentication authentication,
            @PathVariable Long id,
            @Valid @RequestBody LinkedInPostDraftRequest request) {
        User user = (User) authentication.getPrincipal();
        LinkedInPostDraftResponse response = linkedInPostDraftService.generate(
            user.getTenantId(), user.getId(), id, request);
        return ResponseEntity.ok(response);
    }

    /**
     * Wave 30 — real-time slug uniqueness check used by the JobEditor
     * slug field. Resolves companyId from caller's tenant when not
     * supplied, defending against cross-tenant slug-namespace probes.
     */
    @GetMapping("/check-slug")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<SlugCheckResult> checkSlug(
            Authentication authentication,
            @RequestParam("slug") String slug,
            @RequestParam(value = "excludeJobId", required = false) Long excludeJobId) {
        User user = (User) authentication.getPrincipal();
        Long companyId = companyRepository.findByTenantId(user.getTenantId())
            .map(Company::getId)
            .orElse(null);
        SlugCheckResult result = jobPostingService.checkSlugAvailability(
            slug, companyId, excludeJobId);
        return ResponseEntity.ok(result);
    }

    /**
     * Wave 30 — rename a job's slug. Records old slug in slug_history
     * (30-day TTL alias). Returns 409 on collision, 403 on cross-tenant
     * (handled in service via AccessDeniedException), 422 on invalid format.
     */
    @PatchMapping("/{id}/slug")
    @Transactional
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<?> renameSlug(
            Authentication authentication,
            @PathVariable Long id,
            @Valid @RequestBody SlugChangeRequest request) {
        User user = (User) authentication.getPrincipal();
        try {
            JobPostingDto dto = jobPostingService.changeSlug(id, user.getTenantId(), request.slug());
            return ResponseEntity.ok(dto);
        } catch (SlugTakenException ex) {
            Long companyId = companyRepository.findByTenantId(user.getTenantId())
                .map(Company::getId)
                .orElse(null);
            SlugCheckResult check = jobPostingService.checkSlugAvailability(
                request.slug(), companyId, id);
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(Map.of(
                    "error", "slug_taken",
                    "suggested", check.suggested() == null ? "" : check.suggested()
                ));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.unprocessableEntity()
                .body(Map.of("error", "invalid_slug", "detail", ex.getMessage()));
        }
    }

    public record SlugChangeRequest(@NotBlank String slug) {}

    /**
     * Wave 36 — engagement metrics for a single job (visits / interviews /
     * applications). COMPANY_ADMIN only; tenant-scoped (defense in depth):
     * a 404 is returned for cross-tenant ids.
     *
     * <p>Per AGENTS.md "@Transactional boundary", the controller stays at
     * {@code @Transactional(readOnly=true)} and the inner service handles
     * its own boundary — no remap-on-throw conflict here, the service
     * throws {@link jakarta.persistence.EntityNotFoundException} which the
     * GlobalExceptionHandler maps to 404.
     */
    @GetMapping("/{id}/metrics")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<JobMetricsResponse> getMetrics(
            Authentication authentication,
            @PathVariable Long id) {
        User user = (User) authentication.getPrincipal();
        JobMetricsResponse metrics = jobMetricsService.getMetrics(id, user.getTenantId());
        return ResponseEntity.ok(metrics);
    }

    /**
     * Spec 029 / Wave 32 — Reverse Fit Score live preview.
     *
     * <p>Stateless: assembles a transient {@link JobPosting} from the
     * lightweight {@link PreviewTransparencyRequest}, runs the deterministic
     * scorer, returns the badge. No DB writes; safe to call on every
     * keystroke (the admin form debounces).
     *
     * <p>Multi-tenant: the body never leaves the request context. No
     * cross-tenant reads or writes possible — the {@link JobPosting} is
     * built in-memory and discarded. {@code @PreAuthorize("hasRole(...)")}
     * still gates access to prevent anonymous score-mining.
     *
     * <p>Per im-implementer rule #2 (transactional boundary), this read-only
     * endpoint stays {@code @Transactional(readOnly=true)} on the controller
     * because the inner service is pure (no DB). No remap-on-throw conflict.
     */
    @PostMapping("/preview-transparency")
    @Transactional(readOnly = true)
    @PreAuthorize("hasRole('COMPANY_ADMIN')")
    public ResponseEntity<JobTransparencyBadge> previewTransparency(
            @Valid @RequestBody PreviewTransparencyRequest request) {
        JobPosting transientJob = new JobPosting();
        transientJob.setSalaryMin(request.salaryMin());
        transientJob.setSalaryMax(request.salaryMax());
        transientJob.setSalaryCurrency(request.salaryCurrency());
        transientJob.setSalaryPublish(request.salaryPublish() == null ? Boolean.TRUE : request.salaryPublish());
        transientJob.setEquityPctMin(request.equityPctMin());
        transientJob.setEquityPctMax(request.equityPctMax());
        transientJob.setSigningBonusDisclosed(request.signingBonusDisclosed());
        transientJob.setSigningBonusAmount(request.signingBonusAmount());
        transientJob.setWorkRegime(request.workRegime());
        transientJob.setTimezoneOverlapHours(request.timezoneOverlapHours());
        transientJob.setTravelPercent(request.travelPercent());
        transientJob.setTeamSize(request.teamSize());
        transientJob.setAsyncSync(request.asyncSync());
        transientJob.setOncallExpectation(request.oncallExpectation());
        transientJob.setEngPmRatio(request.engPmRatio());
        transientJob.setEngProductRatio(request.engProductRatio());
        transientJob.setPrimaryStack(request.primaryStack());
        transientJob.setSecondaryStack(request.secondaryStack());
        transientJob.setInterviewStagesCount(request.interviewStagesCount());
        transientJob.setInterviewTotalHoursEstimate(request.interviewTotalHoursEstimate());
        transientJob.setTakehome(request.takehome());
        transientJob.setTakehomeHours(request.takehomeHours());
        return ResponseEntity.ok(jobTransparencyService.compute(transientJob));
    }
}
