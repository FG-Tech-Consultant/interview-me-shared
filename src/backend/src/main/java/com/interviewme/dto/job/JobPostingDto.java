package com.interviewme.dto.job;

import com.interviewme.dto.hiringmanager.HiringManagerPreview;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Job posting response DTO. Round-trips back to the React admin form
 * and out to the public job page.
 *
 * <p>Spec 029 (Wave 32) — Reverse Fit Score transparency fields appended
 * after the existing positional fields, plus computed-on-read
 * {@link JobTransparencyBadge}.
 *
 * <p>Spec 030 (Wave 33) — additive {@code hiringManager} preview tail
 * field. Populated when {@code job.hiring_manager_id} is non-null and
 * the HM is not soft-deleted; null otherwise. The public job page
 * reads this to render the "Hiring manager" card with read-more link.
 *
 * <p>Backwards-compatible: every legacy convenience constructor fills
 * both new tails ({@code transparencyBadge} and {@code hiringManager})
 * with {@code null} so existing callers keep compiling.
 *
 * <p>Canonical record header carries 41 fields:
 * <ul>
 *   <li>14 base fields (id … createdAt)</li>
 *   <li>7 company display fields (companySlug … companyHeroImageUrl)</li>
 *   <li>18 reverse-fit fields (equityPctMin … takehomeHours)</li>
 *   <li>1 computed transparency badge (Spec 029)</li>
 *   <li>1 hiring-manager preview (Spec 030)</li>
 * </ul>
 */
public record JobPostingDto(
    Long id,
    String title,
    String slug,
    String description,
    String requirements,
    String benefits,
    String location,
    String workModel,
    String salaryRange,
    String experienceLevel,
    String status,
    List<String> requiredSkills,
    List<String> niceToHaveSkills,
    OffsetDateTime createdAt,
    String companySlug,
    String companyName,
    String companyBrandColor,
    String companyAgentName,
    String companyLogoUrl,
    String companyTagline,
    String companyHeroImageUrl,
    // ── Spec 029 / Wave 32 — Reverse Fit Score transparency fields ──
    BigDecimal equityPctMin,
    BigDecimal equityPctMax,
    Boolean signingBonusDisclosed,
    Integer signingBonusAmount,
    String workRegime,
    Short timezoneOverlapHours,
    Short travelPercent,
    Integer teamSize,
    String asyncSync,
    String oncallExpectation,
    String engPmRatio,
    String engProductRatio,
    List<String> primaryStack,
    List<String> secondaryStack,
    Short interviewStagesCount,
    BigDecimal interviewTotalHoursEstimate,
    Boolean takehome,
    Short takehomeHours,
    // ── Spec 029 — Computed-on-read badge (null on admin paths that don't compute it) ──
    JobTransparencyBadge transparencyBadge,
    // ── Spec 030 / Wave 33 — Hiring Manager linkage ──
    HiringManagerPreview hiringManager
) {
    /** 14-arg legacy: base only. 7 company + 18 reverse-fit + null badge + null HM. */
    public JobPostingDto(
        Long id, String title, String slug, String description,
        String requirements, String benefits, String location, String workModel,
        String salaryRange, String experienceLevel, String status,
        List<String> requiredSkills, List<String> niceToHaveSkills,
        OffsetDateTime createdAt
    ) {
        this(id, title, slug, description, requirements, benefits, location,
            workModel, salaryRange, experienceLevel, status, requiredSkills,
            niceToHaveSkills, createdAt,
            null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null,
            null, null);
    }

    /** 16-arg legacy: base + companySlug/companyName. 5 company + 18 reverse-fit + null badge + null HM. */
    public JobPostingDto(
        Long id, String title, String slug, String description,
        String requirements, String benefits, String location, String workModel,
        String salaryRange, String experienceLevel, String status,
        List<String> requiredSkills, List<String> niceToHaveSkills,
        OffsetDateTime createdAt, String companySlug, String companyName
    ) {
        this(id, title, slug, description, requirements, benefits, location,
            workModel, salaryRange, experienceLevel, status, requiredSkills,
            niceToHaveSkills, createdAt, companySlug, companyName,
            null, null, null, null, null,
            null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null,
            null, null);
    }

    /** 18-arg legacy: base + 4 company. 3 company + 18 reverse-fit + null badge + null HM. */
    public JobPostingDto(
        Long id, String title, String slug, String description,
        String requirements, String benefits, String location, String workModel,
        String salaryRange, String experienceLevel, String status,
        List<String> requiredSkills, List<String> niceToHaveSkills,
        OffsetDateTime createdAt, String companySlug, String companyName,
        String companyBrandColor, String companyAgentName
    ) {
        this(id, title, slug, description, requirements, benefits, location,
            workModel, salaryRange, experienceLevel, status, requiredSkills,
            niceToHaveSkills, createdAt, companySlug, companyName,
            companyBrandColor, companyAgentName,
            null, null, null,
            null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null,
            null, null);
    }

    /**
     * 21-arg legacy: full company-display fields, no reverse-fit.
     * 18 reverse-fit nulls + null badge + null HM.
     */
    public JobPostingDto(
        Long id, String title, String slug, String description,
        String requirements, String benefits, String location, String workModel,
        String salaryRange, String experienceLevel, String status,
        List<String> requiredSkills, List<String> niceToHaveSkills,
        OffsetDateTime createdAt, String companySlug, String companyName,
        String companyBrandColor, String companyAgentName,
        String companyLogoUrl, String companyTagline, String companyHeroImageUrl
    ) {
        this(id, title, slug, description, requirements, benefits, location,
            workModel, salaryRange, experienceLevel, status, requiredSkills,
            niceToHaveSkills, createdAt, companySlug, companyName,
            companyBrandColor, companyAgentName, companyLogoUrl, companyTagline,
            companyHeroImageUrl,
            null, null, null, null, null, null, null, null, null,
            null, null, null, null, null, null, null, null, null,
            null, null);
    }

    /**
     * 39-arg legacy: full reverse-fit, no badge, no HM.
     * Used by service.toDto on admin paths that don't compute the badge.
     */
    public JobPostingDto(
        Long id, String title, String slug, String description,
        String requirements, String benefits, String location, String workModel,
        String salaryRange, String experienceLevel, String status,
        List<String> requiredSkills, List<String> niceToHaveSkills,
        OffsetDateTime createdAt, String companySlug, String companyName,
        String companyBrandColor, String companyAgentName,
        String companyLogoUrl, String companyTagline, String companyHeroImageUrl,
        BigDecimal equityPctMin, BigDecimal equityPctMax,
        Boolean signingBonusDisclosed, Integer signingBonusAmount,
        String workRegime, Short timezoneOverlapHours, Short travelPercent,
        Integer teamSize, String asyncSync, String oncallExpectation,
        String engPmRatio, String engProductRatio,
        List<String> primaryStack, List<String> secondaryStack,
        Short interviewStagesCount, BigDecimal interviewTotalHoursEstimate,
        Boolean takehome, Short takehomeHours
    ) {
        this(id, title, slug, description, requirements, benefits, location,
            workModel, salaryRange, experienceLevel, status, requiredSkills,
            niceToHaveSkills, createdAt, companySlug, companyName,
            companyBrandColor, companyAgentName, companyLogoUrl, companyTagline,
            companyHeroImageUrl,
            equityPctMin, equityPctMax, signingBonusDisclosed, signingBonusAmount,
            workRegime, timezoneOverlapHours, travelPercent, teamSize,
            asyncSync, oncallExpectation, engPmRatio, engProductRatio,
            primaryStack, secondaryStack, interviewStagesCount,
            interviewTotalHoursEstimate, takehome, takehomeHours,
            null, null);
    }

    /**
     * 40-arg legacy: full reverse-fit + badge, no HM. Used by Spec 029
     * paths that compute the transparency badge but don't yet wire HM.
     */
    public JobPostingDto(
        Long id, String title, String slug, String description,
        String requirements, String benefits, String location, String workModel,
        String salaryRange, String experienceLevel, String status,
        List<String> requiredSkills, List<String> niceToHaveSkills,
        OffsetDateTime createdAt, String companySlug, String companyName,
        String companyBrandColor, String companyAgentName,
        String companyLogoUrl, String companyTagline, String companyHeroImageUrl,
        BigDecimal equityPctMin, BigDecimal equityPctMax,
        Boolean signingBonusDisclosed, Integer signingBonusAmount,
        String workRegime, Short timezoneOverlapHours, Short travelPercent,
        Integer teamSize, String asyncSync, String oncallExpectation,
        String engPmRatio, String engProductRatio,
        List<String> primaryStack, List<String> secondaryStack,
        Short interviewStagesCount, BigDecimal interviewTotalHoursEstimate,
        Boolean takehome, Short takehomeHours,
        JobTransparencyBadge transparencyBadge
    ) {
        this(id, title, slug, description, requirements, benefits, location,
            workModel, salaryRange, experienceLevel, status, requiredSkills,
            niceToHaveSkills, createdAt, companySlug, companyName,
            companyBrandColor, companyAgentName, companyLogoUrl, companyTagline,
            companyHeroImageUrl,
            equityPctMin, equityPctMax, signingBonusDisclosed, signingBonusAmount,
            workRegime, timezoneOverlapHours, travelPercent, teamSize,
            asyncSync, oncallExpectation, engPmRatio, engProductRatio,
            primaryStack, secondaryStack, interviewStagesCount,
            interviewTotalHoursEstimate, takehome, takehomeHours,
            transparencyBadge, null);
    }
}
