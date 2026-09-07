package com.interviewme.dto.profile;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

public record CreateProfileRequest(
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

    /**
     * Spec 051 — "who are you outside LinkedIn?". Agent-only context, never shown on
     * the public profile. Capped well below the summary limit on purpose: this is a
     * short honest answer, not a second bio to optimize.
     */
    @Size(max = 2000, message = "Beyond-work answer must not exceed 2000 characters")
    String beyondWork
) {
    /** Pre-spec-051 arity, kept so existing call sites and fixtures compile. */
    public CreateProfileRequest(
        String fullName,
        String headline,
        String summary,
        String location,
        List<String> languages,
        Map<String, String> professionalLinks,
        Map<String, Object> careerPreferences,
        String defaultVisibility
    ) {
        this(fullName, headline, summary, location, languages,
             professionalLinks, careerPreferences, defaultVisibility, null);
    }
}
