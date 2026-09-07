package com.interviewme.dto.company;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CompanyUpdateRequest(
    @NotBlank(message = "Company name is required")
    @Size(max = 255)
    String name,

    String cnpj,
    String website,
    String sector,
    String size,
    String description,
    String logoUrl,
    String country,
    String city,
    List<String> countries,

    /**
     * Empty string is allowed alongside a valid #RRGGBB hex so the
     * Customize Branding "Reset to default" path can clear the persisted
     * value (CompanyMapper converts "" to null via blankToNull). Sending
     * null leaves the existing value unchanged (PATCH semantics).
     */
    @Pattern(regexp = "^(|#[0-9a-fA-F]{6})$", message = "Brand color must be #RRGGBB hex format")
    String brandColor,

    /**
     * Empty string is allowed alongside a valid HTTPS image URL so the
     * Customize Branding "Reset to default" path can clear the persisted
     * value. Sending null leaves the existing value unchanged.
     */
    @Pattern(regexp = "^(|https://.+\\.(jpg|jpeg|png|webp)(\\?.*)?)$",
             flags = Pattern.Flag.CASE_INSENSITIVE,
             message = "Hero image URL must be HTTPS and end in .jpg, .jpeg, .png, or .webp")
    @Size(max = 512)
    String heroImageUrl,

    @Size(max = 80, message = "Tagline must not exceed 80 characters")
    String tagline,

    @Size(max = 30, message = "Agent name must not exceed 30 characters")
    String agentName,

    /**
     * Wave 30 — companySlug. Frozen on the server side once at least one
     * PUBLIC job is live (CompanyService.isCompanySlugFrozen). Sending a
     * non-null slug that differs from the persisted value while frozen
     * returns 409 + {@code company_slug_frozen}.
     */
    @Pattern(regexp = "^[a-z0-9](-?[a-z0-9])*$",
             message = "Slug must be lower-case alphanumeric with hyphens between segments")
    @Size(max = 80)
    String slug,

    /**
     * Wave 30 — structured HQ location fields. countryIso2 mirrors the
     * existing free-text country; the structured value is persisted
     * alongside for matching/sitemap/JSON-LD consumers.
     */
    @Pattern(regexp = "^[A-Z]{2}$", message = "countryIso2 must be a 2-letter ISO 3166 code")
    String countryIso2,

    String admin1Code,
    Long cityGeonamesId,
    java.math.BigDecimal latitude,
    java.math.BigDecimal longitude,

    /**
     * Issue D (2026-05-06) — explicit override flag for the WCAG AA contrast
     * gate on {@code brandColor}. When true AND ratio is in
     * [{@link com.interviewme.moderation.accessibility.AccessibilityValidator#HARD_FLOOR_RATIO}, 4.5),
     * the save is allowed and a warning is logged for audit (paper trail
     * pending W28 audit-row wiring). Below the hard floor (truly unreadable),
     * the save is rejected regardless of the override.
     *
     * <p>Default: {@code null} → treated as {@code false} (current strict
     * behavior). Frontend only sets {@code true} when the user explicitly
     * checks "I understand the contrast risk and want to save anyway".
     */
    Boolean acknowledgeLowContrast
) {
    /**
     * Convenience constructor preserving the pre-Wave-27 10-arg signature.
     */
    public CompanyUpdateRequest(
        String name, String cnpj, String website, String sector, String size,
        String description, String logoUrl, String country, String city, List<String> countries
    ) {
        this(name, cnpj, website, sector, size, description, logoUrl, country, city, countries,
             null, null, null, null, null, null, null, null, null, null, null);
    }

    /** Wave 27 14-arg compat. */
    public CompanyUpdateRequest(
        String name, String cnpj, String website, String sector, String size,
        String description, String logoUrl, String country, String city, List<String> countries,
        String brandColor, String heroImageUrl, String tagline, String agentName
    ) {
        this(name, cnpj, website, sector, size, description, logoUrl, country, city, countries,
             brandColor, heroImageUrl, tagline, agentName, null, null, null, null, null, null, null);
    }

    /** Wave 30 20-arg compat (pre-Issue-D). */
    public CompanyUpdateRequest(
        String name, String cnpj, String website, String sector, String size,
        String description, String logoUrl, String country, String city, List<String> countries,
        String brandColor, String heroImageUrl, String tagline, String agentName,
        String slug, String countryIso2, String admin1Code, Long cityGeonamesId,
        java.math.BigDecimal latitude, java.math.BigDecimal longitude
    ) {
        this(name, cnpj, website, sector, size, description, logoUrl, country, city, countries,
             brandColor, heroImageUrl, tagline, agentName, slug, countryIso2, admin1Code,
             cityGeonamesId, latitude, longitude, null);
    }
}
