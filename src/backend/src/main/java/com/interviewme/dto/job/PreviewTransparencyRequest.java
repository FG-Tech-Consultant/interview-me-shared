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
 * Spec 029 / Wave 32 — payload for the live transparency-score preview
 * endpoint ({@code POST /api/v1/jobs/preview-transparency}).
 *
 * <p>Lightweight subset of {@link CreateJobPostingRequest}: NO title /
 * description / required skills / etc. — only the fields the score
 * function reads. Lets the admin form post in-flight state on every
 * keystroke (debounced) without needing the recruiter to first fill
 * "Title" or "Description" to see the meter move.
 *
 * <p>All fields optional. Same per-field validation contract as Phase 1
 * fields (range limits, regex for ratios, array size limits).
 *
 * <p>Cross-field invariants (im-implementer rule #4 trim-and-map style):
 * {@code equityPctMin ≤ equityPctMax}, {@code salaryMin ≤ salaryMax},
 * {@code signingBonusAmount > 0 when signingBonusDisclosed=true}, and
 * {@code takehomeHours > 0 when takehome=true} are enforced via
 * {@code @AssertTrue} below — same shape used on Create/Update job
 * payloads so the admin form's fieldErrors map cleanly to TextField
 * helperText on save.
 */
public record PreviewTransparencyRequest(
    @Pattern(regexp = "[A-Z]{3}") String salaryCurrency,
    Integer salaryMin,
    Integer salaryMax,
    Boolean salaryPublish,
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
    @PositiveOrZero Short takehomeHours
) {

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
