package com.interviewme.mapper;

import com.interviewme.common.util.CpfValidator;
import com.interviewme.dto.profile.CreateProfileRequest;
import com.interviewme.dto.profile.ProfileResponse;
import com.interviewme.dto.profile.UpdateProfileRequest;
import com.interviewme.model.Profile;

import java.util.Collections;
import java.util.stream.Collectors;

public class ProfileMapper {

    public static Profile toEntity(CreateProfileRequest request) {
        Profile profile = new Profile();
        profile.setFullName(request.fullName());
        profile.setHeadline(request.headline());
        profile.setSummary(request.summary());
        profile.setBeyondWork(request.beyondWork());
        profile.setLocation(request.location());
        profile.setLanguages(request.languages());
        profile.setProfessionalLinks(request.professionalLinks());
        profile.setCareerPreferences(request.careerPreferences());
        profile.setDefaultVisibility(request.defaultVisibility() != null ? request.defaultVisibility() : "private");
        return profile;
    }

    /**
     * Default mapping path — does NOT surface CPF. Kept so existing
     * callers / tests that don't need the CPF gate compile unchanged.
     * The Profile-Info / Profile Editor path uses
     * {@link #toResponseWithCpf(Profile, String, boolean)} instead.
     */
    public static ProfileResponse toResponse(Profile entity) {
        return toResponseWithCpf(entity, null, false);
    }

    /**
     * Profile-Info aware mapping that also exposes the owner's CPF.
     *
     * <p>{@code rawCpf} is the digits-only CPF on the {@code users} row.
     * {@code includeCpf} is true ONLY when the requesting user is the
     * profile owner (defense-in-depth against cross-user PII leakage —
     * the controller / service is the authority on this flag and we
     * also default to {@code false} via {@link #toResponse(Profile)}).
     *
     * <p>LGPD: when {@code includeCpf} is false (cross-user reads), the
     * response field stays {@code null} regardless of what was passed
     * in. CPF is never included on public profile responses (those use
     * {@link com.interviewme.dto.publicprofile.PublicProfileResponse},
     * which has no cpf field).
     */
    public static ProfileResponse toResponseWithCpf(Profile entity, String rawCpf, boolean includeCpf) {
        String cpfDisplay = (includeCpf && rawCpf != null && !rawCpf.isBlank())
            ? CpfValidator.format(rawCpf)
            : null;
        return new ProfileResponse(
            entity.getId(),
            entity.getTenantId(),
            entity.getUserId(),
            entity.getFullName(),
            entity.getHeadline(),
            entity.getSummary(),
            entity.getLocation(),
            entity.getLanguages(),
            entity.getProfessionalLinks(),
            entity.getCareerPreferences(),
            entity.getDefaultVisibility(),
            entity.getSlug(),
            entity.getSlugChangeCount(),
            entity.getViewCount(),
            entity.getCreatedAt(),
            entity.getUpdatedAt(),
            entity.getVersion(),
            entity.getJobExperiences() != null
                ? entity.getJobExperiences().stream()
                    .filter(job -> job.getDeletedAt() == null)
                    .map(JobExperienceMapper::toResponse)
                    .collect(Collectors.toList())
                : Collections.emptyList(),
            entity.getEducation() != null
                ? entity.getEducation().stream()
                    .filter(edu -> edu.getDeletedAt() == null)
                    .map(EducationMapper::toResponse)
                    .collect(Collectors.toList())
                : Collections.emptyList(),
            entity.getAgentName(),
            cpfDisplay,
            entity.getBeyondWork()
        );
    }

    public static void updateEntity(Profile entity, UpdateProfileRequest request) {
        entity.setFullName(request.fullName());
        entity.setHeadline(request.headline());
        entity.setSummary(request.summary());
        entity.setBeyondWork(request.beyondWork());
        entity.setLocation(request.location());
        entity.setLanguages(request.languages());
        entity.setProfessionalLinks(request.professionalLinks());
        entity.setCareerPreferences(request.careerPreferences());
        if (request.defaultVisibility() != null) {
            entity.setDefaultVisibility(request.defaultVisibility());
        }
        if (request.agentName() != null) {
            String trimmed = request.agentName().isBlank() ? null : request.agentName();
            entity.setAgentName(trimmed);
        }
        // CPF is intentionally NOT mapped here. It lives on the User
        // entity (not Profile), is set once at signup
        // (AuthService.registerWithCpf) or via the future
        // /api/v1/account/complete-profile endpoint, and is read-only
        // afterwards. UpdateProfileRequest does not carry a cpf field
        // — even if a hostile client adds one, Jackson will ignore it
        // since the record has no `cpf` component.
    }
}
