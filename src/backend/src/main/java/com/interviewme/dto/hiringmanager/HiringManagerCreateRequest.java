package com.interviewme.dto.hiringmanager;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * Wave 33 / Spec 030 — Hiring Manager create payload.
 *
 * <p>{@code companyId} is optional; when null, the service derives it from
 * the caller's tenant (1:1 tenant→company in v1). {@code slug} is also
 * optional — the service auto-generates from {@code name} when blank.
 *
 * <p>Field-level bean validation only. Bio HTML/XSS rejection and URL
 * scheme allow-list (https only) live in {@link
 * com.interviewme.service.HiringManagerSanitizer} for sharper error
 * messages and defense in depth.
 */
public record HiringManagerCreateRequest(
    @NotBlank(message = "Name is required")
    @Size(max = 150, message = "Name must be at most 150 characters")
    String name,

    @Pattern(regexp = "^[a-z0-9](-?[a-z0-9])*$",
             message = "Slug must be lower-case alphanumeric with hyphens between segments")
    @Size(max = 100, message = "Slug must be at most 100 characters")
    String slug,

    @Pattern(regexp = "^https://.+",
             message = "Photo URL must start with https://")
    @Size(max = 500, message = "Photo URL must be at most 500 characters")
    String photoUrl,

    @Size(max = 5000, message = "Bio must be at most 5000 characters")
    String bioMd,

    @Size(max = 150, message = "Role must be at most 150 characters")
    String role,

    @Min(value = 0, message = "Years in company must be at least 0")
    @Max(value = 60, message = "Years in company must be at most 60")
    Short yearsInCompany,

    @Size(max = 20, message = "At most 20 tech-stack tags")
    List<@Size(max = 32, message = "Each tech-stack tag must be at most 32 characters") String> techStack,

    Map<String, String> links,

    Boolean acceptsDirectMessages,

    Long companyId
) {}
