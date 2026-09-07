package com.interviewme.controller;

import com.interviewme.dto.certification.CertificationResponse;
import com.interviewme.dto.certification.CreateCertificationRequest;
import com.interviewme.dto.education.CreateEducationRequest;
import com.interviewme.dto.education.EducationResponse;
import com.interviewme.dto.experience.CreateProjectRequest;
import com.interviewme.dto.experience.CreateStoryRequest;
import com.interviewme.dto.experience.ProjectResponse;
import com.interviewme.dto.experience.StoryResponse;
import com.interviewme.dto.job.CreateJobExperienceRequest;
import com.interviewme.dto.job.JobExperienceResponse;
import com.interviewme.dto.partner.PartnerAddSkillRequest;
import com.interviewme.dto.partner.ProvisionProfessionalRequest;
import com.interviewme.dto.partner.ProvisionedProfessionalResponse;
import com.interviewme.dto.skill.UserSkillDto;
import com.interviewme.security.OAuth2Principal;
import com.interviewme.service.PartnerProvisioningService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/**
 * Spec 041 — partner integration API. A trusted external system (OAuth2
 * client_credentials with scope {@code professionals:provision}) creates
 * professional accounts and populates their resume. Runs on the public API
 * chain ({@code /api/public/v1/**}); each provisioned professional is isolated
 * in its own tenant and the account stays private/unclaimed until the
 * professional opens the returned {@code claimUrl}.
 */
@RestController
@RequestMapping("/api/public/v1/professionals")
@RequiredArgsConstructor
@Tag(name = "Partner Provisioning", description = "Create and populate professional accounts (Spec 041)")
@SecurityRequirement(name = "oauth2-client-credentials")
public class PartnerController {

    private final PartnerProvisioningService provisioningService;

    @PostMapping
    @PreAuthorize("hasAuthority('SCOPE_professionals:provision')")
    @Operation(summary = "Provision a professional account",
        description = "Creates an unclaimed account + private profile. Returns a one-time claimUrl the professional uses to set a password and accept the Terms/Privacy.")
    public ResponseEntity<ProvisionedProfessionalResponse> provision(
            @AuthenticationPrincipal Jwt token,
            @Valid @RequestBody ProvisionProfessionalRequest request) {
        String clientId = OAuth2Principal.from(token).clientId();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(provisioningService.provision(clientId, request));
    }

    @PostMapping("/{id}/experiences")
    @PreAuthorize("hasAuthority('SCOPE_professionals:provision')")
    @Operation(summary = "Add a job experience to a provisioned professional")
    public ResponseEntity<JobExperienceResponse> addExperience(
            @AuthenticationPrincipal Jwt token,
            @PathVariable Long id,
            @Valid @RequestBody CreateJobExperienceRequest request) {
        String clientId = OAuth2Principal.from(token).clientId();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(provisioningService.addExperience(clientId, id, request));
    }

    @PostMapping("/{id}/education")
    @PreAuthorize("hasAuthority('SCOPE_professionals:provision')")
    @Operation(summary = "Add an education entry")
    public ResponseEntity<EducationResponse> addEducation(
            @AuthenticationPrincipal Jwt token,
            @PathVariable Long id,
            @Valid @RequestBody CreateEducationRequest request) {
        String clientId = OAuth2Principal.from(token).clientId();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(provisioningService.addEducation(clientId, id, request));
    }

    @PostMapping("/{id}/skills")
    @PreAuthorize("hasAuthority('SCOPE_professionals:provision')")
    @Operation(summary = "Add a skill by name (catalog resolved find-or-create)")
    public ResponseEntity<UserSkillDto> addSkill(
            @AuthenticationPrincipal Jwt token,
            @PathVariable Long id,
            @Valid @RequestBody PartnerAddSkillRequest request) {
        String clientId = OAuth2Principal.from(token).clientId();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(provisioningService.addSkill(clientId, id, request));
    }

    @PostMapping("/{id}/experiences/{experienceId}/projects")
    @PreAuthorize("hasAuthority('SCOPE_professionals:provision')")
    @Operation(summary = "Add a project under a job experience")
    public ResponseEntity<ProjectResponse> addProject(
            @AuthenticationPrincipal Jwt token,
            @PathVariable Long id,
            @PathVariable Long experienceId,
            @Valid @RequestBody CreateProjectRequest request) {
        String clientId = OAuth2Principal.from(token).clientId();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(provisioningService.addProject(clientId, id, experienceId, request));
    }

    @PostMapping("/{id}/projects/{projectId}/stories")
    @PreAuthorize("hasAuthority('SCOPE_professionals:provision')")
    @Operation(summary = "Add a STAR story under a project (e.g. a mentorship outcome)")
    public ResponseEntity<StoryResponse> addStory(
            @AuthenticationPrincipal Jwt token,
            @PathVariable Long id,
            @PathVariable Long projectId,
            @Valid @RequestBody CreateStoryRequest request) {
        String clientId = OAuth2Principal.from(token).clientId();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(provisioningService.addStory(clientId, id, projectId, request));
    }

    @PostMapping("/{id}/certifications")
    @PreAuthorize("hasAuthority('SCOPE_professionals:provision')")
    @Operation(summary = "Add a certification")
    public ResponseEntity<CertificationResponse> addCertification(
            @AuthenticationPrincipal Jwt token,
            @PathVariable Long id,
            @Valid @RequestBody CreateCertificationRequest request) {
        String clientId = OAuth2Principal.from(token).clientId();
        return ResponseEntity.status(HttpStatus.CREATED)
            .body(provisioningService.addCertification(clientId, id, request));
    }
}
