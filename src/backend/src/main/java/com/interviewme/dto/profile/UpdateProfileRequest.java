package com.interviewme.dto.profile;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

public record UpdateProfileRequest(
    @NotBlank(message = "Full name is required")
    @Size(max = 255, message = "Full name must not exceed 255 characters")
    String fullName,

    @Size(max = 255, message = "Headline must not exceed 255 characters")
    String headline,

    @Size(max = 5000, message = "Summary must not exceed 5000 characters")
    String summary,

    @Size(max = 255, message = "Location must not exceed 255 characters")
    String location,

    List<String> languages,

    Map<String, String> professionalLinks,

    Map<String, Object> careerPreferences,

    String defaultVisibility,

    @NotNull(message = "Version is required for optimistic locking")
    Long version,

    @Size(max = 30, message = "Agent name must not exceed 30 characters")
    String agentName,

    /**
     * Spec 051 — "who are you outside LinkedIn?". Agent-only context, never shown on
     * the public profile. See {@code Profile#beyondWork}.
     */
    @Size(max = 2000, message = "Beyond-work answer must not exceed 2000 characters")
    String beyondWork
) {
    /** Pre-spec-051 arity (Wave 27 agentName signature). */
    public UpdateProfileRequest(
        String fullName,
        String headline,
        String summary,
        String location,
        List<String> languages,
        Map<String, String> professionalLinks,
        Map<String, Object> careerPreferences,
        String defaultVisibility,
        Long version,
        String agentName
    ) {
        this(fullName, headline, summary, location, languages, professionalLinks,
             careerPreferences, defaultVisibility, version, agentName, null);
    }

    /**
     * Convenience constructor preserving the pre-Wave-27 9-arg signature so
     * existing test fixtures continue to compile. Defaults agentName to null.
     */
    public UpdateProfileRequest(
        String fullName,
        String headline,
        String summary,
        String location,
        List<String> languages,
        Map<String, String> professionalLinks,
        Map<String, Object> careerPreferences,
        String defaultVisibility,
        Long version
    ) {
        this(fullName, headline, summary, location, languages,
             professionalLinks, careerPreferences, defaultVisibility, version, null, null);
    }
}
