package com.interviewme.dto.profile;

import com.interviewme.dto.job.JobExperienceResponse;
import com.interviewme.dto.education.EducationResponse;

import java.time.Instant;
import java.util.List;
import java.util.Map;

public record ProfileResponse(
    Long id,
    Long tenantId,
    Long userId,
    String fullName,
    String headline,
    String summary,
    String location,
    List<String> languages,
    Map<String, String> professionalLinks,
    Map<String, Object> careerPreferences,
    String defaultVisibility,
    String slug,
    Integer slugChangeCount,
    Long viewCount,
    Instant createdAt,
    Instant updatedAt,
    Long version,
    List<JobExperienceResponse> jobs,
    List<EducationResponse> education,
    String agentName,
    /*
     * 2026-05-06 PM feedback (Profile Info CPF surface) — formatted CPF
     * "123.456.789-00" when the requesting user owns this profile, or
     * {@code null} when the requesting user is reading someone else's
     * profile. The frontend uses {@code null} as the "missing or
     * cross-user" signal and does NOT treat it as a validation failure.
     *
     * <p>LGPD: this field MUST stay null on cross-user reads. It is
     * never serialized into public profile DTOs (see
     * {@link com.interviewme.dto.publicprofile.PublicProfileResponse}).
     */
    String cpf,

    /**
     * Spec 051 — the candidate's "who are you outside LinkedIn?" answer.
     *
     * <p>Owner-facing ONLY, so the profile editor can load what they wrote. It is
     * absent from {@link com.interviewme.dto.publicprofile.PublicProfileResponse} and
     * from the partner-facing public API by design — the agent uses it as retrieval
     * context, nobody reads it as a page section.
     */
    String beyondWork
) {
    /** Pre-spec-051 arity (Wave 27 agentName + cpf signature). */
    public ProfileResponse(
        Long id, Long tenantId, Long userId, String fullName, String headline,
        String summary, String location, List<String> languages,
        Map<String, String> professionalLinks, Map<String, Object> careerPreferences,
        String defaultVisibility, String slug, Integer slugChangeCount, Long viewCount,
        Instant createdAt, Instant updatedAt, Long version,
        List<JobExperienceResponse> jobs, List<EducationResponse> education,
        String agentName, String cpf
    ) {
        this(id, tenantId, userId, fullName, headline, summary, location, languages,
             professionalLinks, careerPreferences, defaultVisibility, slug,
             slugChangeCount, viewCount, createdAt, updatedAt, version, jobs, education,
             agentName, cpf, null);
    }

    /**
     * Convenience constructor preserving the pre-Wave-27 19-arg signature so
     * existing test fixtures continue to compile. Defaults agentName + cpf to null.
     */
    public ProfileResponse(
        Long id,
        Long tenantId,
        Long userId,
        String fullName,
        String headline,
        String summary,
        String location,
        List<String> languages,
        Map<String, String> professionalLinks,
        Map<String, Object> careerPreferences,
        String defaultVisibility,
        String slug,
        Integer slugChangeCount,
        Long viewCount,
        Instant createdAt,
        Instant updatedAt,
        Long version,
        List<JobExperienceResponse> jobs,
        List<EducationResponse> education
    ) {
        this(id, tenantId, userId, fullName, headline, summary, location,
             languages, professionalLinks, careerPreferences, defaultVisibility,
             slug, slugChangeCount, viewCount, createdAt, updatedAt, version,
             jobs, education, null, null);
    }

    /**
     * Convenience constructor preserving the post-Wave-27 20-arg signature
     * (agentName, no cpf) so existing test fixtures continue to compile.
     * Defaults cpf to null.
     */
    public ProfileResponse(
        Long id,
        Long tenantId,
        Long userId,
        String fullName,
        String headline,
        String summary,
        String location,
        List<String> languages,
        Map<String, String> professionalLinks,
        Map<String, Object> careerPreferences,
        String defaultVisibility,
        String slug,
        Integer slugChangeCount,
        Long viewCount,
        Instant createdAt,
        Instant updatedAt,
        Long version,
        List<JobExperienceResponse> jobs,
        List<EducationResponse> education,
        String agentName
    ) {
        this(id, tenantId, userId, fullName, headline, summary, location,
             languages, professionalLinks, careerPreferences, defaultVisibility,
             slug, slugChangeCount, viewCount, createdAt, updatedAt, version,
             jobs, education, agentName, null);
    }
}
