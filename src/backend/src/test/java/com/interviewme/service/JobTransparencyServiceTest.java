package com.interviewme.service;

import com.interviewme.dto.job.JobTransparencyBadge;
import com.interviewme.model.JobPosting;
import com.interviewme.model.JobPostingStatus;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 029 / Wave 32 — golden scenarios for the Reverse Fit Score.
 * Determinism is enforced — every assertion uses an exact integer score.
 */
class JobTransparencyServiceTest {

    private final JobTransparencyService service = new JobTransparencyService();

    private static JobPosting baseJob() {
        JobPosting j = new JobPosting();
        j.setId(1L);
        j.setTenantId(1L);
        j.setTitle("Test Job");
        j.setSlug("test-job");
        j.setDescription("desc");
        j.setStatus(JobPostingStatus.ACTIVE);
        j.setSalaryPublish(true);
        return j;
    }

    private static JobPosting fullyDisclosedJob() {
        JobPosting j = baseJob();
        j.setSalaryMin(50_000);
        j.setSalaryMax(80_000);
        j.setSalaryCurrency("USD");
        j.setEquityPctMin(BigDecimal.valueOf(0.10));
        j.setEquityPctMax(BigDecimal.valueOf(0.50));
        j.setSigningBonusDisclosed(true);
        j.setSigningBonusAmount(5000);
        j.setWorkRegime("REMOTE");
        j.setTimezoneOverlapHours((short) 4);
        j.setTravelPercent((short) 10);
        j.setTeamSize(8);
        j.setAsyncSync("ASYNC_FIRST");
        j.setOncallExpectation("BUSINESS_HOURS");
        j.setEngPmRatio("5:1");
        j.setEngProductRatio("8:1");
        j.setPrimaryStack(List.of("TypeScript", "React", "PostgreSQL", "Docker"));
        j.setSecondaryStack(List.of("Python"));
        j.setInterviewStagesCount((short) 3);
        j.setInterviewTotalHoursEstimate(BigDecimal.valueOf(4.5));
        j.setTakehome(true);
        j.setTakehomeHours((short) 4);
        return j;
    }

    @Test
    void allNullScoresZero() {
        JobTransparencyBadge badge = service.compute(baseJob());
        assertThat(badge.score()).isZero();
        assertThat(badge.isTransparent()).isFalse();
        assertThat(badge.disclosedFieldCount()).isZero();
        assertThat(badge.hiddenByEmployerCategories()).isEmpty();
    }

    @Test
    void allFilledScoresHundred() {
        JobTransparencyBadge badge = service.compute(fullyDisclosedJob());
        assertThat(badge.score()).isEqualTo(100);
        assertThat(badge.isTransparent()).isTrue();
        assertThat(badge.missingFieldHints()).isEmpty();
    }

    @Test
    void salaryHiddenRenormalizesToHundred() {
        JobPosting j = fullyDisclosedJob();
        j.setSalaryPublish(false);
        JobTransparencyBadge badge = service.compute(j);
        assertThat(badge.score()).isEqualTo(100);
        assertThat(badge.hiddenByEmployerCategories()).containsExactly("compensation");
    }

    @Test
    void salaryHiddenButOtherCompensationFieldsCount() {
        JobPosting j = baseJob();
        j.setSalaryPublish(false);
        j.setEquityPctMin(BigDecimal.ZERO);
        j.setEquityPctMax(BigDecimal.valueOf(0.5));
        j.setSigningBonusDisclosed(false);
        // 15 / 80 * 100 = 18.75 → 19
        assertThat(service.compute(j).score()).isEqualTo(19);
    }

    @Test
    void takehomeFalseAutoCreditsHoursWeight() {
        JobPosting j = baseJob();
        j.setTakehome(false);
        // takehome (4) + auto-credited takehome_hours (4) = 8
        assertThat(service.compute(j).score()).isEqualTo(8);
    }

    @Test
    void takehomeTrueRequiresHoursToScoreFully() {
        JobPosting j = baseJob();
        j.setTakehome(true);
        assertThat(service.compute(j).score()).isEqualTo(4);
        j.setTakehomeHours((short) 4);
        assertThat(service.compute(j).score()).isEqualTo(8);
    }

    @Test
    void salaryTripleRequiresAllThreeToCount() {
        JobPosting j = baseJob();
        j.setSalaryMin(50_000);
        j.setSalaryMax(80_000);
        assertThat(service.compute(j).score()).isZero();
        j.setSalaryCurrency("USD");
        assertThat(service.compute(j).score()).isEqualTo(20);
    }

    @Test
    void equityPairRequiresBothEnds() {
        JobPosting j = baseJob();
        j.setEquityPctMin(BigDecimal.valueOf(0.1));
        assertThat(service.compute(j).score()).isZero();
        j.setEquityPctMax(BigDecimal.valueOf(0.5));
        assertThat(service.compute(j).score()).isEqualTo(8);
    }

    @Test
    void primaryStackRequiresThreePlusItems() {
        JobPosting j = baseJob();
        j.setPrimaryStack(List.of("TypeScript", "React"));
        assertThat(service.compute(j).score()).isZero();
        j.setPrimaryStack(List.of("TypeScript", "React", "PostgreSQL"));
        assertThat(service.compute(j).score()).isEqualTo(10);
    }

    @Test
    void secondaryStackDoesNotAffectScore() {
        JobPosting j = baseJob();
        j.setSecondaryStack(List.of("Python", "Go", "Rust", "Kotlin", "Scala"));
        assertThat(service.compute(j).score()).isZero();
    }

    @Test
    void signingBonusFalseStillCounts() {
        JobPosting j = baseJob();
        j.setSigningBonusDisclosed(false);
        assertThat(service.compute(j).score()).isEqualTo(7);
    }

    @Test
    void halfUpRoundingExactBoundary() {
        assertThat(JobTransparencyService.roundHalfUp(0.5)).isEqualTo(1);
        assertThat(JobTransparencyService.roundHalfUp(79.5)).isEqualTo(80);
        assertThat(JobTransparencyService.roundHalfUp(79.4)).isEqualTo(79);
        assertThat(JobTransparencyService.roundHalfUp(80.5)).isEqualTo(81);
    }

    @Test
    void renormalizationRoundingProducesExpectedScore() {
        JobPosting j = baseJob();
        j.setSalaryPublish(false);
        j.setEquityPctMin(BigDecimal.ZERO);
        j.setEquityPctMax(BigDecimal.ONE);                // 8
        j.setSigningBonusDisclosed(true);                 // 7
        j.setWorkRegime("REMOTE");                        // 7
        j.setTimezoneOverlapHours((short) 4);             // 4
        j.setTravelPercent((short) 0);                    // 4
        j.setTeamSize(5);                                 // 5
        j.setAsyncSync("ASYNC_FIRST");                    // 4
        j.setOncallExpectation("NONE");                   // 6
        j.setPrimaryStack(List.of("a", "b", "c"));        // 10
        j.setInterviewStagesCount((short) 3);             // 6
        j.setTakehome(false);                             // 4 + 4
        // Sum = 8+7+7+4+4+5+4+6+10+6+8 = 69 of 80 → 86.25 → 86
        assertThat(service.compute(j).score()).isEqualTo(86);
    }

    @Test
    void compensationCategoryOnlyScoresCompensation() {
        JobPosting j = baseJob();
        j.setSalaryMin(50_000);
        j.setSalaryMax(80_000);
        j.setSalaryCurrency("USD");
        j.setEquityPctMin(BigDecimal.ZERO);
        j.setEquityPctMax(BigDecimal.ONE);
        j.setSigningBonusDisclosed(true);
        JobTransparencyBadge badge = service.compute(j);
        assertThat(badge.score()).isEqualTo(35);
        assertThat(badge.categoryBreakdown().compensation()).isEqualTo(100);
        assertThat(badge.categoryBreakdown().regime()).isZero();
    }

    @Test
    void regimeCategorySubscoreIsolated() {
        JobPosting j = baseJob();
        j.setWorkRegime("HYBRID");
        j.setTimezoneOverlapHours((short) 4);
        // 11 / 15 ≈ 73.33 → 73
        assertThat(service.compute(j).categoryBreakdown().regime()).isEqualTo(73);
    }

    @Test
    void cultureCategorySubscoreIsolated() {
        JobPosting j = baseJob();
        j.setTeamSize(5);
        j.setAsyncSync("MIXED");
        // 9 / 20 = 45
        assertThat(service.compute(j).categoryBreakdown().culture()).isEqualTo(45);
    }

    @Test
    void stackCategorySubscoreBinary() {
        JobPosting j = baseJob();
        j.setPrimaryStack(List.of("a", "b"));
        assertThat(service.compute(j).categoryBreakdown().stack()).isZero();
        j.setPrimaryStack(List.of("a", "b", "c"));
        assertThat(service.compute(j).categoryBreakdown().stack()).isEqualTo(100);
    }

    @Test
    void processCategorySubscoreIsolated() {
        JobPosting j = baseJob();
        j.setInterviewStagesCount((short) 3);
        j.setInterviewTotalHoursEstimate(BigDecimal.valueOf(4.0));
        j.setTakehome(true);
        // 16 / 20 = 80
        assertThat(service.compute(j).categoryBreakdown().process()).isEqualTo(80);
    }

    @Test
    void hiddenCategoriesIncludeCompensationWhenSalaryPublishFalse() {
        JobPosting j = baseJob();
        j.setSalaryPublish(false);
        assertThat(service.compute(j).hiddenByEmployerCategories())
            .containsExactly("compensation");
    }

    @Test
    void hiddenCategoriesEmptyByDefault() {
        assertThat(service.compute(baseJob()).hiddenByEmployerCategories()).isEmpty();
    }

    @Test
    void disclosedFieldCountTracksFilledFields() {
        JobPosting j = baseJob();
        assertThat(service.compute(j).disclosedFieldCount()).isZero();
        j.setWorkRegime("REMOTE");
        j.setTeamSize(5);
        j.setAsyncSync("MIXED");
        assertThat(service.compute(j).disclosedFieldCount()).isEqualTo(3);
    }

    @Test
    void disclosedFieldCountTreatsHiddenSalaryAsDisclosed() {
        JobPosting j = baseJob();
        j.setSalaryPublish(false);
        assertThat(service.compute(j).disclosedFieldCount()).isEqualTo(1);
    }

    @Test
    void disclosedFieldCountFullJobIsAtLeastFifteen() {
        int n = service.compute(fullyDisclosedJob()).disclosedFieldCount();
        assertThat(n).isGreaterThanOrEqualTo(15);
    }

    @Test
    void missingHintsReturnsTopThreeByWeight() {
        JobPosting j = baseJob();
        JobTransparencyBadge badge = service.compute(j);
        assertThat(badge.missingFieldHints()).hasSize(3);
        assertThat(badge.missingFieldHints().get(0)).isEqualTo("salary");
        assertThat(badge.missingFieldHints().get(1)).isEqualTo("primaryStack");
    }

    @Test
    void missingHintsEmptyWhenAlreadyTransparent() {
        assertThat(service.compute(fullyDisclosedJob()).missingFieldHints()).isEmpty();
    }

    @Test
    void missingHintsExcludesSalaryWhenHidden() {
        JobPosting j = baseJob();
        j.setSalaryPublish(false);
        assertThat(service.compute(j).missingFieldHints()).doesNotContain("salary");
    }

    @Test
    void thresholdAtEightyMakesTransparent() {
        JobPosting j = baseJob();
        j.setSalaryMin(50_000);
        j.setSalaryMax(80_000);
        j.setSalaryCurrency("USD");
        j.setEquityPctMin(BigDecimal.ZERO);
        j.setEquityPctMax(BigDecimal.ONE);
        j.setSigningBonusDisclosed(true);
        j.setWorkRegime("REMOTE");
        j.setTimezoneOverlapHours((short) 4);
        j.setTravelPercent((short) 0);
        j.setTeamSize(5);
        j.setAsyncSync("MIXED");
        j.setOncallExpectation("NONE");
        j.setEngPmRatio("5:1");
        j.setEngProductRatio("8:1");
        j.setInterviewStagesCount((short) 2);
        j.setInterviewTotalHoursEstimate(BigDecimal.valueOf(2.0));
        j.setTakehome(false);
        // 35 + 15 + 20 + 0 + 20 = 90
        JobTransparencyBadge badge = service.compute(j);
        assertThat(badge.score()).isEqualTo(90);
        assertThat(badge.isTransparent()).isTrue();
    }

    @Test
    void deterministicAcrossRepeatedCalls() {
        JobPosting j = fullyDisclosedJob();
        int s1 = service.computeScore(j);
        int s2 = service.computeScore(j);
        int s3 = service.compute(j).score();
        assertThat(s1).isEqualTo(s2).isEqualTo(s3).isEqualTo(100);
    }

    @Test
    void blankStringTreatedAsMissing() {
        JobPosting j = baseJob();
        j.setWorkRegime("");
        j.setAsyncSync("   ");
        assertThat(service.compute(j).score()).isZero();
    }

    @Test
    void nullJobReturnsEmptyBadge() {
        JobTransparencyBadge badge = service.compute(null);
        assertThat(badge.score()).isZero();
        assertThat(badge.isTransparent()).isFalse();
    }

    @Test
    void onlyTakehomeHoursWithoutBooleanScoresZero() {
        JobPosting j = baseJob();
        j.setTakehomeHours((short) 4);
        assertThat(service.compute(j).score()).isZero();
    }

    @Test
    void engPmRatioBlankExcluded() {
        JobPosting j = baseJob();
        j.setEngPmRatio("   ");
        assertThat(service.compute(j).score()).isZero();
    }

    @Test
    void hintsTopThreeOrderedByWeightDescending() {
        JobPosting j = baseJob();
        j.setPrimaryStack(List.of("a", "b", "c"));
        JobTransparencyBadge badge = service.compute(j);
        assertThat(badge.missingFieldHints()).hasSize(3);
        assertThat(badge.missingFieldHints().get(0)).isEqualTo("salary");
        assertThat(badge.missingFieldHints()).doesNotContain("primaryStack");
    }

    @Test
    void categoryBreakdownIsAlwaysZeroToHundred() {
        JobTransparencyBadge badge = service.compute(fullyDisclosedJob());
        assertThat(badge.categoryBreakdown().compensation()).isBetween(0, 100);
        assertThat(badge.categoryBreakdown().regime()).isBetween(0, 100);
        assertThat(badge.categoryBreakdown().culture()).isBetween(0, 100);
        assertThat(badge.categoryBreakdown().stack()).isBetween(0, 100);
        assertThat(badge.categoryBreakdown().process()).isBetween(0, 100);
    }
}
