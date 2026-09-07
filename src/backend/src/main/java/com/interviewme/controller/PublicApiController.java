package com.interviewme.controller;

import com.interviewme.dto.publicapi.PageResponse;
import com.interviewme.dto.publicapi.PublicApiApplicationResponse;
import com.interviewme.dto.publicapi.PublicApiCandidateDetailResponse;
import com.interviewme.dto.publicapi.PublicApiCandidateResponse;
import com.interviewme.dto.publicapi.PublicApiJobResponse;
import com.interviewme.dto.publicapi.SkillTaxonomyResponse;
import com.interviewme.dto.job.CreateJobPostingRequest;
import com.interviewme.dto.job.JobPostingDto;
import com.interviewme.dto.job.LeadDto;
import com.interviewme.dto.job.UpdateJobPostingRequest;
import com.interviewme.dto.job.UpdateLeadStatusRequest;
import com.interviewme.dto.publiccompany.PublicCompanyResponse;
import com.interviewme.dto.profile.ProfileResponse;
import com.interviewme.dto.profile.UpdateProfileRequest;
import com.interviewme.security.OAuth2Principal;
import com.interviewme.service.PublicApiService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/public/v1")
@RequiredArgsConstructor
public class PublicApiController {

    private final PublicApiService publicApiService;

    @GetMapping("/companies/{slug}")
    public ResponseEntity<PublicCompanyResponse> getCompany(@PathVariable String slug) {
        return ResponseEntity.ok(publicApiService.getPublicCompany(slug));
    }

    /**
     * Spec 029 / Wave 32 — {@code minTransparency} filter (0–100). Returned
     * jobs all carry a Reverse Fit Score ≥ {@code minTransparency}. Default 0
     * (no filter) preserves backwards compatibility with v1.48.x callers.
     * Combined AND-style with the existing pagination params.
     */
    @GetMapping("/jobs")
    @PreAuthorize("hasAuthority('SCOPE_jobs:read')")
    public ResponseEntity<PageResponse<PublicApiJobResponse>> listJobs(
            @AuthenticationPrincipal Jwt token,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(value = "minTransparency", defaultValue = "0")
                @jakarta.validation.constraints.Min(0)
                @jakarta.validation.constraints.Max(100) int minTransparency) {
        OAuth2Principal principal = OAuth2Principal.from(token);
        return ResponseEntity.ok(publicApiService.listJobs(
            principal.tenantId(), page, size, minTransparency));
    }

    @GetMapping("/jobs/{id}")
    @PreAuthorize("hasAuthority('SCOPE_jobs:read')")
    public ResponseEntity<PublicApiJobResponse> getJob(
            @AuthenticationPrincipal Jwt token,
            @PathVariable Long id) {
        OAuth2Principal principal = OAuth2Principal.from(token);
        return ResponseEntity.ok(publicApiService.getJob(principal.tenantId(), id));
    }

    /**
     * ADR-007 EP-2 — slug-keyed read mirroring {@link #getJob}. Same scope and
     * tenant isolation; 404 for unknown slug, 403 for cross-tenant.
     */
    @GetMapping("/jobs/by-slug/{slug}")
    @PreAuthorize("hasAuthority('SCOPE_jobs:read')")
    public ResponseEntity<PublicApiJobResponse> getJobBySlug(
            @AuthenticationPrincipal Jwt token,
            @PathVariable String slug) {
        OAuth2Principal principal = OAuth2Principal.from(token);
        return ResponseEntity.ok(publicApiService.getJobBySlug(principal.tenantId(), slug));
    }

    @PostMapping("/jobs")
    @PreAuthorize("hasAuthority('SCOPE_jobs:write')")
    public ResponseEntity<JobPostingDto> createJob(
            @AuthenticationPrincipal Jwt token,
            @Valid @RequestBody CreateJobPostingRequest request) {
        OAuth2Principal principal = OAuth2Principal.from(token);
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(publicApiService.createJob(principal.tenantId(), request));
    }

    @PatchMapping("/jobs/{id}")
    @PreAuthorize("hasAuthority('SCOPE_jobs:write')")
    public ResponseEntity<JobPostingDto> updateJob(
            @AuthenticationPrincipal Jwt token,
            @PathVariable Long id,
            @Valid @RequestBody UpdateJobPostingRequest request) {
        OAuth2Principal principal = OAuth2Principal.from(token);
        return ResponseEntity.ok(publicApiService.updateJob(principal.tenantId(), id, request));
    }

    @DeleteMapping("/jobs/{id}")
    @PreAuthorize("hasAuthority('SCOPE_jobs:write')")
    public ResponseEntity<Void> deleteJob(
            @AuthenticationPrincipal Jwt token,
            @PathVariable Long id) {
        OAuth2Principal principal = OAuth2Principal.from(token);
        publicApiService.deleteJob(principal.tenantId(), id);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/jobs/{id}/applications")
    @PreAuthorize("hasAuthority('SCOPE_applications:read')")
    public ResponseEntity<PageResponse<PublicApiApplicationResponse>> listApplications(
            @AuthenticationPrincipal Jwt token,
            @PathVariable Long id,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        OAuth2Principal principal = OAuth2Principal.from(token);
        return ResponseEntity.ok(publicApiService.listApplications(principal.tenantId(), id, page, size));
    }

    @GetMapping("/profile/me")
    @PreAuthorize("hasAuthority('SCOPE_profile:read')")
    public ResponseEntity<ProfileResponse> getOwnProfile(@AuthenticationPrincipal Jwt token) {
        OAuth2Principal principal = OAuth2Principal.from(token);
        return ResponseEntity.ok(publicApiService.getOwnProfile(principal));
    }

    @PutMapping("/profile/me")
    @PreAuthorize("hasAuthority('SCOPE_profile:write')")
    public ResponseEntity<ProfileResponse> updateOwnProfile(
            @AuthenticationPrincipal Jwt token,
            @Valid @RequestBody UpdateProfileRequest request) {
        OAuth2Principal principal = OAuth2Principal.from(token);
        return ResponseEntity.ok(publicApiService.updateOwnProfile(principal, request));
    }

    @PatchMapping("/applications/{id}/status")
    @PreAuthorize("hasAuthority('SCOPE_applications:write')")
    public ResponseEntity<LeadDto> updateApplicationStatus(
            @AuthenticationPrincipal Jwt token,
            @PathVariable Long id,
            @Valid @RequestBody UpdateLeadStatusRequest request) {
        OAuth2Principal principal = OAuth2Principal.from(token);
        return ResponseEntity.ok(publicApiService.updateApplicationStatus(principal.tenantId(), id, request.status()));
    }

    /**
     * ADR-007 EP-1 — filtered candidate search. Filters are AND-combined; each
     * is optional. <code>skills</code> accepts a CSV (e.g.
     * <code>?skills=java,kotlin</code>) or repeated query params.
     */
    @GetMapping("/candidates/search")
    @PreAuthorize("hasAuthority('SCOPE_candidates:search')")
    public ResponseEntity<PageResponse<PublicApiCandidateResponse>> searchCandidates(
            @RequestParam(required = false) String role,
            @RequestParam(required = false) String seniority,
            @RequestParam(required = false) String location,
            @RequestParam(required = false) String skills,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        List<String> skillsList = parseCsv(skills);
        return ResponseEntity.ok(publicApiService.searchCandidates(
            role, seniority, location, skillsList, page, size));
    }

    @GetMapping("/candidates/{id}")
    @PreAuthorize("hasAuthority('SCOPE_candidates:read')")
    public ResponseEntity<PublicApiCandidateDetailResponse> getCandidate(
            @AuthenticationPrincipal Jwt token,
            @PathVariable Long id) {
        OAuth2Principal principal = OAuth2Principal.from(token);
        return ResponseEntity.ok(publicApiService.getCandidate(id, principal));
    }

    /**
     * ADR-007 EP-5 — public skill taxonomy. No auth: taxonomy is global and
     * intended for external agents to normalize skill names before search.
     * 1h Cache-Control encourages CDN caching.
     */
    @GetMapping("/skills/taxonomy")
    public ResponseEntity<SkillTaxonomyResponse> getSkillTaxonomy(
            @RequestParam(required = false) String category) {
        SkillTaxonomyResponse body = publicApiService.getSkillTaxonomy(category);
        return ResponseEntity.ok()
            .cacheControl(CacheControl.maxAge(1, TimeUnit.HOURS).cachePublic())
            .body(body);
    }

    private static List<String> parseCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(","))
            .map(String::trim)
            .filter(s -> !s.isEmpty())
            .toList();
    }
}
