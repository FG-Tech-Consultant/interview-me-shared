package com.interviewme.dto.job;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/**
 * Job-update payload. All fields optional — null means "no change".
 *
 * <p>Spec 029 (Wave 32) — additive Reverse Fit Score transparency fields.
 * Same field set as {@link CreateJobPostingRequest}; null indicates "no
 * change". Cross-field validation deferred to a later slice that adds
 * the {@code @AssertTrue} method described in plan T008.
 *
 * <p>Spec 030 (Wave 33) — additive {@code hiringManagerId} field for
 * linking/unlinking a HiringManager. Sentinel encoding:
 * <ul>
 *   <li>{@code null} — no change.</li>
 *   <li>positive Long — link to that HM (service validates same-tenant).</li>
 *   <li>{@code 0L} — explicit unlink (clear FK).</li>
 * </ul>
 */
public record UpdateJobPostingRequest(
    @Size(max = 255) String title,
    String description,
    String requirements,
    String benefits,
    @Size(max = 255) String location,
    @Size(max = 50) String workModel,
    @Size(max = 100) String salaryRange,
    @Size(max = 50) String experienceLevel,
    String status,
    List<String> requiredSkills,
    List<String> niceToHaveSkills,
    // ── Wave 31 additions ──
    @Size(max = 32) String roleFamily,
    @Size(max = 16) String seniority,
    @Pattern(regexp = "[A-Z]{3}") String salaryCurrency,
    Integer salaryMin,
    Integer salaryMax,
    Boolean salaryPublish,
    // ── Spec 029 / Wave 32 — Reverse Fit Score transparency fields ──
    @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal equityPctMin,
    @DecimalMin("0.00") @DecimalMax("100.00") BigDecimal equityPctMax,
    Boolean signingBonusDisclosed,
    @PositiveOrZero Integer signingBonusAmount,
    @Pattern(regexp = "REMOTE|HYBRID|ONSITE") String workRegime,
    @Min(0) @Max(8) Short timezoneOverlapHours,
    @Min(0) @Max(100) Short travelPercent,
    @Min(1) Integer teamSize,
    @Pattern(regexp = "ASYNC_FIRST|SYNC_FIRST|MIXED") String asyncSync,
    @Pattern(regexp = "NONE|BUSINESS_HOURS|ROTATION_24_7") String oncallExpectation,
    @Pattern(regexp = "^\\d+:\\d+$") @Size(max = 10) String engPmRatio,
    @Pattern(regexp = "^\\d+:\\d+$") @Size(max = 10) String engProductRatio,
    @Size(max = 8) List<@Size(max = 40) String> primaryStack,
    @Size(max = 8) List<@Size(max = 40) String> secondaryStack,
    @Min(1) @Max(10) Short interviewStagesCount,
    @DecimalMin("0.0") BigDecimal interviewTotalHoursEstimate,
    Boolean takehome,
    @PositiveOrZero Short takehomeHours,
    // ── Spec 030 / Wave 33 — Hiring Manager linkage ──
    @PositiveOrZero Long hiringManagerId
) {

    // Spec 029 / Wave 32 — cross-field invariants. Same shape as
    // CreateJobPostingRequest so fieldErrors map identically across
    // create/update paths (rule #4).
    @AssertTrue(message = "equityPctMin must be ≤ equityPctMax")
    public boolean isEquityRangeValid() {
        if (equityPctMin == null || equityPctMax == null) return true;
        return equityPctMin.compareTo(equityPctMax) <= 0;
    }

    @AssertTrue(message = "salaryMin must be ≤ salaryMax")
    public boolean isSalaryRangeValid() {
        if (salaryMin == null || salaryMax == null) return true;
        return salaryMin <= salaryMax;
    }

    @AssertTrue(message = "signingBonusAmount must be > 0 when signingBonusDisclosed=true")
    public boolean isSigningBonusConsistent() {
        if (!Boolean.TRUE.equals(signingBonusDisclosed)) return true;
        return signingBonusAmount != null && signingBonusAmount > 0;
    }

    @AssertTrue(message = "takehomeHours must be > 0 when takehome=true")
    public boolean isTakehomeConsistent() {
        if (!Boolean.TRUE.equals(takehome)) return true;
        return takehomeHours != null && takehomeHours > 0;
    }
}
