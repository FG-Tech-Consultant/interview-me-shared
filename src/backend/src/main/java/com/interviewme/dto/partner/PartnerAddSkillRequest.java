package com.interviewme.dto.partner;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Spec 041 — partner adds a skill BY NAME (the global Skill catalog is resolved
 * find-or-create, mirroring the LinkedIn importer), unlike the first-party API
 * which references an existing {@code skillId}.
 */
public record PartnerAddSkillRequest(
    @NotBlank @Size(max = 255) String name,
    @Min(0) @Max(70) Integer yearsOfExperience,
    @NotNull @Min(1) @Max(5) Integer proficiencyDepth,
    @Size(max = 20) String confidenceLevel,
    @Size(max = 20) String visibility
) {}
