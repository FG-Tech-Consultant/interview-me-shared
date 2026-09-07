package com.interviewme.service;

import com.interviewme.billing.config.BillingProperties;
import com.interviewme.billing.exception.InsufficientBalanceException;
import com.interviewme.billing.model.CoinWallet;
import com.interviewme.billing.model.RefType;
import com.interviewme.billing.service.CoinWalletService;
import com.interviewme.dto.publicapi.PageResponse;
import com.interviewme.dto.publicapi.PublicApiApplicationResponse;
import com.interviewme.dto.publicapi.PublicApiCandidateDetailResponse;
import com.interviewme.dto.publicapi.PublicApiCandidateResponse;
import com.interviewme.dto.publicapi.PublicApiJobResponse;
import com.interviewme.dto.publicapi.SkillTaxonomyEntry;
import com.interviewme.dto.publicapi.SkillTaxonomyResponse;
import com.interviewme.dto.job.CreateJobPostingRequest;
import com.interviewme.dto.job.JobPostingDto;
import com.interviewme.dto.job.LeadDto;
import com.interviewme.dto.job.UpdateJobPostingRequest;
import com.interviewme.dto.publiccompany.PublicCompanyResponse;
import com.interviewme.dto.profile.ProfileResponse;
import com.interviewme.dto.profile.UpdateProfileRequest;
import com.interviewme.mapper.ProfileMapper;
import com.interviewme.model.ApplicationStatus;
import com.interviewme.model.Company;
import com.interviewme.model.JobApplication;
import com.interviewme.model.JobPosting;
import com.interviewme.model.Profile;
import com.interviewme.model.Skill;
import com.interviewme.model.User;
import com.interviewme.repository.CompanyRepository;
import com.interviewme.repository.JobApplicationRepository;
import com.interviewme.repository.JobPostingRepository;
import com.interviewme.repository.ProfileRepository;
import com.interviewme.repository.SkillRepository;
import com.interviewme.repository.UserRepository;
import com.interviewme.security.OAuth2Principal;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

@Service
@RequiredArgsConstructor
@Slf4j
public class PublicApiService {

    private static final int CANDIDATE_REVEAL_COST_DEFAULT = 5;

    private final JobPostingRepository jobPostingRepository;
    private final JobApplicationRepository jobApplicationRepository;
    private final ProfileRepository profileRepository;
    private final CompanyRepository companyRepository;
    private final UserRepository userRepository;
    private final SkillRepository skillRepository;
    private final PublicCompanyService publicCompanyService;
    private final JobPostingService jobPostingService;
    private final LeadsService leadsService;
    private final ProfileService profileService;
    private final CoinWalletService coinWalletService;
    private final BillingProperties billingProperties;
    private final JobTransparencyService jobTransparencyService;

    @Transactional(readOnly = true)
    public PublicCompanyResponse getPublicCompany(String slug) {
        return publicCompanyService.getBySlug(slug);
    }

    @Transactional(readOnly = true)
    public PageResponse<PublicApiJobResponse> listJobs(Long tenantId, int page, int size) {
        return listJobs(tenantId, page, size, 0);
    }

    /**
     * Spec 029 / Wave 32 — list with optional {@code minTransparency} filter.
     *
     * <p>Default {@code minTransparency=0} preserves the v1.48.x contract.
     * For non-zero thresholds we currently filter post-fetch in memory
     * because the score is computed-on-read (no persisted column). This is
     * acceptable for v1.49 dataset sizes (≤1k jobs per tenant) but DOES
     * violate the project performance rule at scale — a follow-up will
     * push the filter into a SQL CASE expression via Spring Data
     * Specifications, mirroring {@link TransparencyWeights}. See plan
     * §"JobPostingTransparencyCriteria" / Phase 2 task T013.
     */
    @Transactional(readOnly = true)
    public PageResponse<PublicApiJobResponse> listJobs(
            Long tenantId, int page, int size, int minTransparency) {
        Pageable pageable = PageRequest.of(page, Math.min(size, 100));
        if (minTransparency <= 0) {
            return PageResponse.from(jobPostingRepository
                .findByTenantIdAndDeletedAtIsNullOrderByCreatedAtDesc(tenantId, pageable)
                .map(PublicApiService::toJobResponse));
        }
        // TODO(spec-029): replace with SQL CASE Specification when dataset > 1k.
        List<PublicApiJobResponse> filtered = jobPostingRepository
            .findByTenantIdAndDeletedAtIsNullOrderByCreatedAtDesc(tenantId, Pageable.unpaged())
            .stream()
            .filter(j -> jobTransparencyService.computeScore(j) >= minTransparency)
            .map(PublicApiService::toJobResponse)
            .toList();
        int from = page * pageable.getPageSize();
        int to = Math.min(from + pageable.getPageSize(), filtered.size());
        List<PublicApiJobResponse> pageContent = from >= filtered.size()
            ? List.of()
            : filtered.subList(from, to);
        return new PageResponse<>(
            pageContent, page, pageable.getPageSize(),
            (long) filtered.size(),
            (int) Math.ceil((double) filtered.size() / pageable.getPageSize())
        );
    }

    @Transactional(readOnly = true)
    public PublicApiJobResponse getJob(Long tenantId, Long id) {
        JobPosting job = jobPostingRepository.findById(id)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + id));
        if (!tenantId.equals(job.getTenantId())) {
            throw new AccessDeniedException("cross-tenant job read blocked");
        }
        if (job.getDeletedAt() != null) {
            throw new EntityNotFoundException("Job posting not found: " + id);
        }
        return toJobResponse(job);
    }

    /**
     * ADR-007 EP-2 — slug-keyed lookup mirroring {@link #getJob(Long, Long)}.
     * Same tenant scoping (cross-tenant slug match returns 403, not 404, to
     * avoid leaking which slugs exist in other tenants).
     */
    @Transactional(readOnly = true)
    public PublicApiJobResponse getJobBySlug(Long tenantId, String slug) {
        JobPosting job = jobPostingRepository.findBySlugAndDeletedAtIsNull(slug)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + slug));
        if (!tenantId.equals(job.getTenantId())) {
            throw new AccessDeniedException("cross-tenant job read blocked");
        }
        return toJobResponse(job);
    }

    @Transactional
    public JobPostingDto createJob(Long tenantId, CreateJobPostingRequest request) {
        if (request.companyId() == null) {
            throw new IllegalArgumentException("companyId required for job creation");
        }
        Company company = companyRepository.findById(request.companyId())
            .orElseThrow(() -> new EntityNotFoundException(
                "Company not found: " + request.companyId()));
        if (!tenantId.equals(company.getTenantId())) {
            throw new AccessDeniedException("cross-tenant company write blocked");
        }
        return jobPostingService.createJobPosting(tenantId, company.getId(), request);
    }

    @Transactional
    public JobPostingDto updateJob(Long tenantId, Long id, UpdateJobPostingRequest request) {
        JobPosting job = jobPostingRepository.findById(id)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + id));
        if (!tenantId.equals(job.getTenantId())) {
            throw new AccessDeniedException("cross-tenant job write blocked");
        }
        return jobPostingService.updateJobPosting(id, tenantId, request);
    }

    @Transactional
    public void deleteJob(Long tenantId, Long id) {
        JobPosting job = jobPostingRepository.findById(id)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + id));
        if (!tenantId.equals(job.getTenantId())) {
            throw new AccessDeniedException("cross-tenant job delete blocked");
        }
        jobPostingService.deleteJobPosting(id, tenantId);
    }

    @Transactional(readOnly = true)
    public PageResponse<PublicApiApplicationResponse> listApplications(Long tenantId, Long jobId, int page, int size) {
        JobPosting job = jobPostingRepository.findById(jobId)
            .orElseThrow(() -> new EntityNotFoundException("Job posting not found: " + jobId));
        if (!tenantId.equals(job.getTenantId())) {
            throw new AccessDeniedException("cross-tenant application read blocked");
        }
        Pageable pageable = PageRequest.of(page, Math.min(size, 100));
        return PageResponse.from(jobApplicationRepository
            .findByJobPostingIdAndTenantIdAndDeletedAtIsNull(jobId, tenantId, pageable)
            .map(PublicApiService::toApplicationResponse));
    }

    @Transactional(readOnly = true)
    public ProfileResponse getOwnProfile(OAuth2Principal principal) {
        Long userId = requireUserId(principal);
        Profile profile = profileRepository.findByUserIdAndDeletedAtIsNull(userId)
            .orElseThrow(() -> new EntityNotFoundException("Profile not found for user"));
        if (!principal.tenantId().equals(profile.getTenantId())) {
            throw new AccessDeniedException("cross-tenant profile access blocked");
        }
        return ProfileMapper.toResponse(profile);
    }

    @Transactional
    public ProfileResponse updateOwnProfile(OAuth2Principal principal, UpdateProfileRequest request) {
        Long userId = requireUserId(principal);
        Profile profile = profileRepository.findByUserIdAndDeletedAtIsNull(userId)
            .orElseThrow(() -> new EntityNotFoundException("Profile not found for user"));
        if (!principal.tenantId().equals(profile.getTenantId())) {
            throw new AccessDeniedException("cross-tenant profile access blocked");
        }
        return profileService.updateProfile(profile.getId(), request);
    }

    @Transactional
    public LeadDto updateApplicationStatus(Long tenantId, Long applicationId, ApplicationStatus status) {
        return leadsService.updateStatus(tenantId, applicationId, status);
    }

    @Transactional(readOnly = true)
    public PageResponse<PublicApiCandidateResponse> searchCandidates(int page, int size) {
        return searchCandidates(null, null, null, null, page, size);
    }

    /**
     * ADR-007 EP-1 — filtered candidate search. All filters AND-combined; an
     * absent filter is a no-op. Skills are matched case-insensitively against
     * canonical names in the <code>skill</code> catalog (recruiter agents can
     * normalize via <code>GET /skills/taxonomy</code> first).
     */
    @Transactional(readOnly = true)
    public PageResponse<PublicApiCandidateResponse> searchCandidates(
            String role, String seniority, String location, List<String> skills,
            int page, int size) {
        Pageable pageable = PageRequest.of(page, Math.min(size, 100));

        String roleParam = blankToNull(role);
        String seniorityParam = blankToNull(seniority);
        String locationParam = blankToNull(location);
        List<String> skillsParam = normalizeSkills(skills);
        boolean skillsEmpty = skillsParam.isEmpty();
        // JPA cannot bind an empty IN list — pass a sentinel value that will
        // never match (gated by the :skillsEmpty short-circuit anyway).
        List<String> skillsForBinding = skillsEmpty ? List.of("__none__") : skillsParam;

        return PageResponse.from(profileRepository
            .findSearchableCandidatesFiltered(
                roleParam, seniorityParam, locationParam,
                skillsForBinding, skillsEmpty, pageable)
            .map(PublicApiService::toMaskedCandidateResponse));
    }

    /**
     * ADR-007 EP-5 — public skill taxonomy. Sourced from the existing
     * <code>skill</code> table seeded by {@code SkillTaxonomySeedService}.
     * No authentication: the taxonomy is global, identical across tenants,
     * and intended to help external agents normalize skill names before
     * calling {@link #searchCandidates}.
     */
    @Transactional(readOnly = true)
    public SkillTaxonomyResponse getSkillTaxonomy(String category) {
        List<Skill> skills = (category == null || category.isBlank())
            ? skillRepository.findByIsActiveTrueOrderByName()
            : skillRepository.findByCategoryIgnoreCaseAndIsActiveTrueOrderByName(category.trim());

        List<SkillTaxonomyEntry> entries = new ArrayList<>(skills.size());
        for (Skill s : skills) {
            entries.add(new SkillTaxonomyEntry(
                s.getName(),
                s.getCategory(),
                s.getTags() == null ? Collections.emptyList() : s.getTags()
            ));
        }
        return new SkillTaxonomyResponse(entries);
    }

    /**
     * Reveals the full PII projection of a candidate. Routes through the
     * coin wallet (<code>RefType.CONTACT_REVEAL</code>) so the recruiter
     * pays for each reveal — same accounting model as the visitor reveal
     * flow used by {@link VisitorService#revealContact}. Insufficient
     * balance bubbles up as <code>InsufficientBalanceException</code>
     * which the global handler maps to HTTP 402.
     *
     * <p>ADR-007 EP-7 — the response carries
     * {@code walletBalanceAfter} so MCP agents can surface "balance now N"
     * to the end user without a follow-up wallet GET.
     */
    @Transactional
    public PublicApiCandidateDetailResponse getCandidate(Long id, OAuth2Principal principal) {
        Profile profile = profileRepository.findSearchableCandidateById(id)
            .orElseThrow(() -> new EntityNotFoundException("Candidate not found: " + id));

        int cost = billingProperties.getCosts()
            .getOrDefault("CONTACT_REVEAL", CANDIDATE_REVEAL_COST_DEFAULT);
        try {
            coinWalletService.spend(
                principal.tenantId(),
                cost,
                RefType.CONTACT_REVEAL,
                "candidate:" + id,
                "Public API candidate reveal");
        } catch (InsufficientBalanceException e) {
            log.info("Candidate reveal blocked tenantId={} candidateId={} required={} available={}",
                principal.tenantId(), id, e.getRequired(), e.getAvailable());
            throw e;
        }

        // Re-read the wallet inside the same transaction to surface the
        // post-debit balance. getOrCreateWallet runs in its own transaction
        // (REQUIRES_NEW) but the spend above already committed the new
        // balance to the row, so the read sees it.
        CoinWallet wallet = coinWalletService.getOrCreateWallet(principal.tenantId());
        Long walletBalanceAfter = wallet.getBalance();

        log.info("Public API candidate reveal tenantId={} clientId={} candidateId={} cost={} balanceAfter={}",
            principal.tenantId(), principal.clientId(), id, cost, walletBalanceAfter);

        User candidateUser = userRepository.findById(profile.getUserId()).orElse(null);
        return toDetailedCandidateResponse(profile, candidateUser, walletBalanceAfter);
    }

    private static Long requireUserId(OAuth2Principal principal) {
        Long userId = principal.userId();
        if (userId == null) {
            throw new AccessDeniedException(
                "profile/me requires user-delegated grant (authorization_code+PKCE). "
                    + "client_credentials cannot impersonate a user.");
        }
        return userId;
    }

    private static String blankToNull(String s) {
        if (s == null) {
            return null;
        }
        String trimmed = s.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static List<String> normalizeSkills(List<String> skills) {
        if (skills == null || skills.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(skills.size());
        for (String s : skills) {
            if (s == null) continue;
            String t = s.trim().toLowerCase(Locale.ROOT);
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    private static PublicApiJobResponse toJobResponse(JobPosting job) {
        return new PublicApiJobResponse(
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
            job.getCreatedAt()
        );
    }

    private static PublicApiApplicationResponse toApplicationResponse(JobApplication application) {
        return new PublicApiApplicationResponse(
            application.getId(),
            application.getJobPostingId(),
            application.getCandidateName(),
            application.getCandidateEmail(),
            application.getStatus().name(),
            application.getSource().name(),
            application.getFitScore(),
            application.getMatchedSkills(),
            application.getGapSkills(),
            application.getCreatedAt(),
            application.getUpdatedAt()
        );
    }

    /**
     * Masked candidate projection — no PII. Skills/seniority/matchScore are
     * not yet stored on Profile; populated as null until Wave 22 lands the
     * search index. Keeping the slot wired so the response shape is stable
     * for clients during the rollout.
     */
    private static PublicApiCandidateResponse toMaskedCandidateResponse(Profile profile) {
        return new PublicApiCandidateResponse(
            profile.getId(),
            profile.getHeadline(),
            null,
            null,
            profile.getLocation(),
            null
        );
    }

    private static PublicApiCandidateDetailResponse toDetailedCandidateResponse(
            Profile profile, User user, Long walletBalanceAfter) {
        return new PublicApiCandidateDetailResponse(
            profile.getId(),
            profile.getFullName(),
            profile.getHeadline(),
            profile.getSummary(),
            profile.getLocation(),
            profile.getLanguages(),
            profile.getProfessionalLinks(),
            user != null ? user.getEmail() : null,
            null,
            walletBalanceAfter
        );
    }
}
