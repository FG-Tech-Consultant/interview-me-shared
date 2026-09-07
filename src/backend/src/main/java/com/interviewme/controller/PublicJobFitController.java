package com.interviewme.controller;

import com.interviewme.aichat.resilience.LlmResilience;
import com.interviewme.aichat.resilience.LlmResilienceMode;
import com.interviewme.consent.ConsentAuditService;
import com.interviewme.consent.PolicyService;
import com.interviewme.consent.PolicyType;
import com.interviewme.dto.hiringmanager.HiringManagerPreview;
import com.interviewme.dto.job.JobFitChatRequest;
import com.interviewme.dto.job.JobFitChatResponse;
import com.interviewme.dto.job.JobPostingDto;
import com.interviewme.dto.job.JobTransparencyBadge;
import com.interviewme.dto.job.LeaveContactRequest;
import com.interviewme.dto.job.LeaveContactResponse;
import com.interviewme.model.Company;
import com.interviewme.model.JobPosting;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.HiringManagerRepository;
import com.interviewme.service.JobFitChatService;
import com.interviewme.service.JobMetricsService;
import com.interviewme.service.JobPostingService;
import com.interviewme.service.JobTransparencyService;
import com.interviewme.service.PublicJobLeaveContactService;
import jakarta.persistence.EntityNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/public/jobs")
@RequiredArgsConstructor
@Slf4j
public class PublicJobFitController {

    private final JobFitChatService jobFitChatService;
    private final CompanyRepository companyRepository;
    private final PublicJobLeaveContactService leaveContactService;
    private final JobPostingService jobPostingService;
    private final JobTransparencyService jobTransparencyService;
    /** Spec 030 — populates the {@code hiringManager} preview on the
     *  public job DTO so the job page can render the HM card. */
    private final HiringManagerRepository hiringManagerRepository;
    /** Wave 36 — record per-session anonymous visits to power the
     *  COMPANY_ADMIN engagement metrics card. */
    private final JobMetricsService jobMetricsService;
    /** Spec 039/040 — consent audit for the anonymous job-fit chat. */
    private final ConsentAuditService consentAuditService;
    /** Spec 040 — data-driven current legal-document versions for the consent gate. */
    private final PolicyService policyService;

    /** Spec 040 — the JobFit visitor accepts the current Terms/Privacy versions. */
    public record JobFitConsentRequest(
        @NotBlank String visitorToken,
        int termsVersion,
        int privacyVersion
    ) {}

    public record JobFitConsentResponse(boolean accepted, int termsVersion, int privacyVersion) {}

    /**
     * Wave 30 — canonical hierarchical lookup
     * GET /api/public/jobs/{companySlug}/{jobSlug}.
     */
    @GetMapping("/{companySlug}/{jobSlug}")
    public ResponseEntity<JobPostingDto> getCanonical(
            @PathVariable String companySlug,
            @PathVariable String jobSlug) {
        JobPosting job = jobPostingService.findByCompanySlugAndJobSlug(companySlug, jobSlug)
            .orElseThrow(() -> new EntityNotFoundException(
                "Job posting not found: " + companySlug + "/" + jobSlug));
        return ResponseEntity.ok(toDto(job));
    }

    /**
     * Wave 30 — legacy single-segment URL resolver. Returns the canonical
     * (companySlug, jobSlug) for the JS-side redirect, or 404 once the
     * 30-day alias TTL has elapsed for renamed slugs.
     */
    @GetMapping("/{slug}/resolve")
    public ResponseEntity<Map<String, String>> resolveLegacy(@PathVariable String slug) {
        JobPosting job = jobPostingService.findByLegacySlug(slug)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + slug));
        Company company = job.getCompanyId() != null
            ? companyRepository.findById(job.getCompanyId()).orElse(null)
            : null;
        String companySlug = company != null ? company.getSlug() : null;
        if (companySlug == null) {
            // Cannot build canonical URL without companySlug — surface as 404.
            throw new EntityNotFoundException("Job posting has no canonical company slug");
        }
        return ResponseEntity.ok(Map.of(
            "companySlug", companySlug,
            "jobSlug", job.getSlug()
        ));
    }

    /**
     * GET /api/public/jobs/{slug} — legacy single-segment route. Looks up
     * the job (slug or alias), returns the same DTO shape as before for
     * back-compat with crawlers + un-updated frontend builds. Frontend
     * uses /resolve + 301 for canonical-URL navigation.
     *
     * <p>Transaction lives in the service. Per AGENTS.md "@Transactional boundary",
     * controllers do not catch service-thrown RuntimeExceptions inside their own
     * @Transactional — that combination causes UnexpectedRollbackException → 500.
     */
    @GetMapping("/{slug}")
    public ResponseEntity<JobPostingDto> getJobPosting(@PathVariable String slug) {
        JobPosting job = jobPostingService.findByLegacySlug(slug)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + slug));
        return ResponseEntity.ok(toDto(job));
    }

    /**
     * POST /api/public/jobs/{slug}/consent — Spec 040 explicit consent gate for
     * the anonymous JobFit chat. Records ANON_CHAT consent (ip/user-agent/locale
     * + accepted versions) keyed by the client-minted visitor token; rejects a
     * stale acceptance (submitted version != current) with 409.
     */
    @PostMapping("/{slug}/consent")
    public ResponseEntity<JobFitConsentResponse> acceptConsent(
            @PathVariable String slug,
            @Valid @RequestBody JobFitConsentRequest request,
            HttpServletRequest httpRequest) {
        int currentTerms = policyService.currentVersion(PolicyType.TERMS);
        int currentPrivacy = policyService.currentVersion(PolicyType.PRIVACY);

        if (request.termsVersion() != currentTerms || request.privacyVersion() != currentPrivacy) {
            log.info("JobFit consent stale slug={} submittedT={} submittedP={} currentT={} currentP={}",
                slug, request.termsVersion(), request.privacyVersion(), currentTerms, currentPrivacy);
            return ResponseEntity.status(HttpStatus.CONFLICT)
                .body(new JobFitConsentResponse(false, currentTerms, currentPrivacy));
        }

        consentAuditService.recordExplicitAnonChatConsent(
            request.visitorToken(),
            null,
            resolveClientIp(httpRequest),
            httpRequest.getHeader("User-Agent"),
            httpRequest.getHeader(HttpHeaders.ACCEPT_LANGUAGE),
            "job_fit_chat:" + slug,
            currentTerms,
            currentPrivacy);

        return ResponseEntity.ok(new JobFitConsentResponse(true, currentTerms, currentPrivacy));
    }

    /**
     * POST /api/public/jobs/{slug}/chat — chat with AI about job fit (no auth required).
     *
     * <p>Spec 040 — consent is now EXPLICIT: the visitor must have accepted via
     * the in-chat gate (keyed by visitorToken) before any answer is produced.
     * No prior acceptance → 428 Precondition Required, and the UI re-shows the gate.
     */
    @PostMapping("/{slug}/chat")
    @LlmResilience(value = LlmResilienceMode.GRACEFUL_FALLBACK, retryAfterSeconds = 10,
        rationale = "anonymous visitor surface; never 5xx for brand protection")
    public ResponseEntity<JobFitChatResponse> chat(
            @PathVariable String slug,
            @Valid @RequestBody JobFitChatRequest request,
            @RequestHeader(name = HttpHeaders.ACCEPT_LANGUAGE, required = false) String acceptLanguage,
            HttpServletRequest httpRequest) {
        if (!consentAuditService.hasAnonChatConsent(request.visitorToken())) {
            log.info("JobFit chat blocked (no consent) slug={}", slug);
            return ResponseEntity.status(HttpStatus.PRECONDITION_REQUIRED).build();
        }

        log.info("Job fit chat slug={} messageLength={} acceptLang={}", slug,
            request.message() != null ? request.message().length() : 0, acceptLanguage);
        // Agent A — pass Accept-Language so anonymous pt-BR visitors get
        // Portuguese LLM output instead of falling through to company.locale.
        JobFitChatResponse response = jobFitChatService.chat(slug, request, acceptLanguage);
        return ResponseEntity.ok(response);
    }

    /**
     * Wave 36 — record an anonymous visit to a public job page. The body
     * carries a {@code sessionToken} (uuid generated by the frontend on
     * mount and persisted to {@code sessionStorage}); duplicate calls in
     * the same session collapse to a single row via a unique index.
     *
     * <p>Returns 204 unconditionally — visit recording is a best-effort
     * side channel; failures must not break the public page.
     *
     * <p>Per AGENTS.md "@Transactional boundary", the transaction lives
     * in the service. Controller has no @Transactional so a duplicate-key
     * race in the service can be caught and converted to no-op without
     * tripping UnexpectedRollbackException.
     */
    @PostMapping("/{slug}/visit")
    public ResponseEntity<Void> recordVisit(
            @PathVariable String slug,
            @RequestBody(required = false) VisitRequest request,
            HttpServletRequest httpRequest) {
        try {
            JobPosting job = jobPostingService.findByLegacySlug(slug)
                .orElse(null);
            if (job == null) {
                return ResponseEntity.noContent().build();
            }
            String token = request != null ? request.sessionToken() : null;
            jobMetricsService.recordVisit(
                job.getId(),
                job.getTenantId(),
                token,
                resolveClientIp(httpRequest),
                httpRequest.getHeader("User-Agent"));
        } catch (Exception ex) {
            log.warn("Visit recording failed slug={} err={}", slug, ex.getMessage());
        }
        return ResponseEntity.noContent().build();
    }

    public record VisitRequest(String sessionToken) {}

    private static String resolveClientIp(HttpServletRequest req) {
        String fwd = req.getHeader("X-Forwarded-For");
        if (fwd != null && !fwd.isBlank()) {
            // Take the leftmost address (original client; the rest are proxies).
            int comma = fwd.indexOf(',');
            return (comma > 0 ? fwd.substring(0, comma) : fwd).trim();
        }
        return req.getRemoteAddr();
    }

    /**
     * POST /api/public/jobs/{slug}/leave-contact — anonymous candidate drops
     * contact details + chat session token + last fit score, becoming a lead
     * in the recruiter's pipeline. Idempotent on (job, email).
     */
    @PostMapping("/{slug}/leave-contact")
    public ResponseEntity<LeaveContactResponse> leaveContact(
            @PathVariable String slug,
            @Valid @RequestBody LeaveContactRequest request) {
        log.info("Leave contact slug={} email={}", slug, request.email());
        LeaveContactResponse response = leaveContactService.leaveContact(slug, request);
        return ResponseEntity.ok(response);
    }

    private JobPostingDto toDto(JobPosting job) {
        Company company = job.getCompanyId() != null
            ? companyRepository.findById(job.getCompanyId()).orElse(null)
            : null;
        String companySlug = company != null ? company.getSlug() : null;
        String companyName = company != null ? company.getName() : null;
        String companyBrandColor = company != null ? company.getBrandColor() : null;
        String companyAgentName = company != null ? company.getAgentName() : null;
        String companyLogoUrl = company != null ? company.getLogoUrl() : null;
        String companyTagline = company != null ? company.getTagline() : null;
        String companyHeroImageUrl = company != null ? company.getHeroImageUrl() : null;
        // Spec 029 (Wave 32) — compute Reverse Fit Score badge on every public read.
        JobTransparencyBadge badge = jobTransparencyService.compute(job);
        // Spec 030 — render the HM preview on the public job DTO. Tenant guard
        // (defense in depth): HM must belong to the same tenant as the job.
        HiringManagerPreview hmPreview = null;
        if (job.getHiringManagerId() != null) {
            hmPreview = hiringManagerRepository
                .findByIdAndDeletedAtIsNull(job.getHiringManagerId())
                .filter(hm -> job.getTenantId().equals(hm.getTenantId()))
                .map(hm -> new HiringManagerPreview(
                    hm.getId(), hm.getSlug(), hm.getName(), hm.getPhotoUrl(), hm.getRole()))
                .orElse(null);
        }
        return new JobPostingDto(
            job.getId(),
            job.getTitle(),
            job.getSlug(),
            job.getDescription(),
            job.getRequirements(),
            job.getBenefits(),
            job.getLocation(),
            job.getWorkModel(),
            job.getSalaryRange(),
            job.getExperienceLevel(),
            job.getStatus().name(),
            job.getRequiredSkills(),
            job.getNiceToHaveSkills(),
            job.getCreatedAt(),
            companySlug,
            companyName,
            companyBrandColor,
            companyAgentName,
            companyLogoUrl,
            companyTagline,
            companyHeroImageUrl,
            job.getEquityPctMin(), job.getEquityPctMax(),
            job.getSigningBonusDisclosed(), job.getSigningBonusAmount(),
            job.getWorkRegime(), job.getTimezoneOverlapHours(), job.getTravelPercent(),
            job.getTeamSize(), job.getAsyncSync(), job.getOncallExpectation(),
            job.getEngPmRatio(), job.getEngProductRatio(),
            job.getPrimaryStack(), job.getSecondaryStack(),
            job.getInterviewStagesCount(), job.getInterviewTotalHoursEstimate(),
            job.getTakehome(), job.getTakehomeHours(),
            badge,
            hmPreview
        );
    }
}
