package com.interviewme.dto.job;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

/**
 * Job-creation payload shared between the first-party
 * <code>/api/v1/jobs</code> controller and the public API
 * <code>/api/public/v1/jobs</code> controller.
 *
 * <p><strong>{@code companyId}</strong> is optional at the DTO level for
 * backwards compatibility with the first-party flow (which derives the
 * company from the authenticated user's tenant). The public API
 * (<code>PublicApiService.createJob</code>) enforces it as required and
 * verifies the company belongs to the caller's tenant — see
 * <a href="https://datatracker.ietf.org/doc/html/rfc7807">RFC 7807</a>
 * problem details for cross-tenant rejections.
 *
 * <p>Wave 31 — additive structured fields used by the job-creation
 * wizard. All optional; existing v1.41.x callers omit them and continue
 * working unchanged.
 *
 * <p>Spec 029 (Wave 32) — additive Reverse Fit Score transparency fields.
 * All NULLABLE / optional; legacy v1.42.x callers omit them and continue
 * working unchanged. Field-level bean-validation (Min/Max ranges,
 * Pattern, Size) only — cross-field validation
 * (e.g. {@code equity_pct_min ≤ equity_pct_max}) is deferred to a later
 * slice that adds the {@code @AssertTrue} method described in plan T008.
 *
 * <p>Spec 030 (Wave 33) — additive {@code hiringManagerId} for linking
 * a HM at create time. Optional; service verifies same-tenant before
 * persist.
 */
public record CreateJobPostingRequest(
    @Positive(message = "companyId must be positive when provided") Long companyId,
    @NotBlank @Size(max = 255) String title,
    @NotBlank String description,
    String requirements,
    String benefits,
    @Size(max = 255) String location,
    @Size(max = 50) String workModel,
    @Size(max = 100) String salaryRange,
    @Size(max = 50) String experienceLevel,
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
    @Positive Long hiringManagerId
) {

    // Spec 029 / Wave 32 — cross-field invariants. Per im-implementer
    // rule #4, fieldErrors from these @AssertTrue methods map to
    // TextField helperText (not the generic Alert banner).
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
