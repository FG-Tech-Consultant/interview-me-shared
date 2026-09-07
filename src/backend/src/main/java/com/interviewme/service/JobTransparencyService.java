package com.interviewme.service;

import com.interviewme.dto.job.JobTransparencyBadge;
import com.interviewme.dto.job.JobTransparencyBadge.CategoryBreakdown;
import com.interviewme.model.JobPosting;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Spec 029 / Wave 32 — Reverse Fit Score (anti-Gupy transparency layer).
 *
 * <p>Pure-function service. Maps a {@link JobPosting} (or a transient
 * "preview" job built from in-flight admin form state) to a
 * {@link JobTransparencyBadge}.
 *
 * <p>Determinism: same inputs always produce the same outputs. No clocks,
 * no randomness, no I/O.
 *
 * <p>Renormalization: when {@code salary_publish=false}, the salary triple
 * weight ({@value TransparencyWeights#W_SALARY_TRIPLE}) is removed from
 * BOTH numerator and denominator. The remaining 80-pt base is renormalized
 * to 100.
 *
 * <p>Multi-tenant: this service never queries the DB. Callers (controllers
 * and other services) enforce tenant isolation; pure compute only.
 */
@Service
@Slf4j
public class JobTransparencyService {

    public JobTransparencyBadge compute(JobPosting job) {
        if (job == null) {
            return JobTransparencyBadge.empty();
        }

        boolean compensationHidden = Boolean.FALSE.equals(job.getSalaryPublish());

        int compensationEarned = scoreCompensation(job, compensationHidden);
        int regimeEarned = scoreRegime(job);
        int cultureEarned = scoreCulture(job);
        int stackEarned = scoreStack(job);
        int processEarned = scoreProcess(job);

        int compensationDenom = compensationHidden
            ? (TransparencyWeights.CAT_TOTAL_COMPENSATION - TransparencyWeights.W_SALARY_TRIPLE)
            : TransparencyWeights.CAT_TOTAL_COMPENSATION;

        int totalEarned = compensationEarned + regimeEarned + cultureEarned
            + stackEarned + processEarned;
        int totalDenom = compensationDenom
            + TransparencyWeights.CAT_TOTAL_REGIME
            + TransparencyWeights.CAT_TOTAL_CULTURE
            + TransparencyWeights.CAT_TOTAL_STACK
            + TransparencyWeights.CAT_TOTAL_PROCESS;

        int score = totalDenom == 0 ? 0 : roundHalfUp((totalEarned * 100.0) / totalDenom);

        CategoryBreakdown breakdown = new CategoryBreakdown(
            percent(compensationEarned, compensationDenom),
            percent(regimeEarned, TransparencyWeights.CAT_TOTAL_REGIME),
            percent(cultureEarned, TransparencyWeights.CAT_TOTAL_CULTURE),
            percent(stackEarned, TransparencyWeights.CAT_TOTAL_STACK),
            percent(processEarned, TransparencyWeights.CAT_TOTAL_PROCESS)
        );

        List<String> hidden = compensationHidden ? List.of("compensation") : List.of();

        int disclosedFieldCount = countDisclosedFields(job, compensationHidden);
        List<String> hints = score >= TransparencyWeights.THRESHOLD
            ? List.of()
            : missingHints(job, compensationHidden);

        boolean isTransparent = score >= TransparencyWeights.THRESHOLD;

        log.info("transparency.computed jobId={} score={} isTransparent={} disclosedFields={} hidden={}",
            job.getId(), score, isTransparent, disclosedFieldCount, hidden);

        return new JobTransparencyBadge(
            score, isTransparent, disclosedFieldCount, breakdown, hidden, hints
        );
    }

    /** Convenience for tests + SQL parity ITs. */
    public int computeScore(JobPosting job) {
        return compute(job).score();
    }

    // ─────────── Per-category scoring ───────────────────────────────────

    private int scoreCompensation(JobPosting job, boolean compensationHidden) {
        int earned = 0;
        if (!compensationHidden) {
            if (job.getSalaryMin() != null && job.getSalaryMax() != null
                    && notBlank(job.getSalaryCurrency())) {
                earned += TransparencyWeights.W_SALARY_TRIPLE;
            }
        }
        if (job.getEquityPctMin() != null && job.getEquityPctMax() != null) {
            earned += TransparencyWeights.W_EQUITY_PAIR;
        }
        if (job.getSigningBonusDisclosed() != null) {
            earned += TransparencyWeights.W_SIGNING_BONUS_DISCLOSED;
        }
        return earned;
    }

    private int scoreRegime(JobPosting job) {
        int earned = 0;
        if (notBlank(job.getWorkRegime())) earned += TransparencyWeights.W_WORK_REGIME;
        if (job.getTimezoneOverlapHours() != null) earned += TransparencyWeights.W_TIMEZONE_OVERLAP;
        if (job.getTravelPercent() != null) earned += TransparencyWeights.W_TRAVEL_PERCENT;
        return earned;
    }

    private int scoreCulture(JobPosting job) {
        int earned = 0;
        if (job.getTeamSize() != null) earned += TransparencyWeights.W_TEAM_SIZE;
        if (notBlank(job.getAsyncSync())) earned += TransparencyWeights.W_ASYNC_SYNC;
        if (notBlank(job.getOncallExpectation())) earned += TransparencyWeights.W_ONCALL;
        if (notBlank(job.getEngPmRatio())) earned += TransparencyWeights.W_ENG_PM_RATIO;
        if (notBlank(job.getEngProductRatio())) earned += TransparencyWeights.W_ENG_PRODUCT_RATIO;
        return earned;
    }

    private int scoreStack(JobPosting job) {
        List<String> primary = job.getPrimaryStack();
        if (primary != null && primary.size() >= TransparencyWeights.STACK_MIN_ITEMS) {
            return TransparencyWeights.W_PRIMARY_STACK;
        }
        return 0;
    }

    private int scoreProcess(JobPosting job) {
        int earned = 0;
        if (job.getInterviewStagesCount() != null) earned += TransparencyWeights.W_INTERVIEW_STAGES;
        if (job.getInterviewTotalHoursEstimate() != null) earned += TransparencyWeights.W_INTERVIEW_HOURS;
        if (job.getTakehome() != null) {
            earned += TransparencyWeights.W_TAKEHOME;
            if (Boolean.FALSE.equals(job.getTakehome())) {
                // takehome=false auto-credits the hours weight (N/A).
                earned += TransparencyWeights.W_TAKEHOME_HOURS;
            } else if (Boolean.TRUE.equals(job.getTakehome()) && job.getTakehomeHours() != null) {
                earned += TransparencyWeights.W_TAKEHOME_HOURS;
            }
        }
        return earned;
    }

    // ─────────── Hints ─────────────────────────────────────────────────

    private List<String> missingHints(JobPosting job, boolean compensationHidden) {
        List<MissingField> missing = new ArrayList<>();

        if (!compensationHidden && (job.getSalaryMin() == null || job.getSalaryMax() == null
                || !notBlank(job.getSalaryCurrency()))) {
            missing.add(new MissingField("salary", TransparencyWeights.W_SALARY_TRIPLE));
        }
        if (job.getEquityPctMin() == null || job.getEquityPctMax() == null) {
            missing.add(new MissingField("equity", TransparencyWeights.W_EQUITY_PAIR));
        }
        if (job.getSigningBonusDisclosed() == null) {
            missing.add(new MissingField("signingBonusDisclosed",
                TransparencyWeights.W_SIGNING_BONUS_DISCLOSED));
        }
        if (!notBlank(job.getWorkRegime())) {
            missing.add(new MissingField("workRegime", TransparencyWeights.W_WORK_REGIME));
        }
        if (job.getTimezoneOverlapHours() == null) {
            missing.add(new MissingField("timezoneOverlapHours",
                TransparencyWeights.W_TIMEZONE_OVERLAP));
        }
        if (job.getTravelPercent() == null) {
            missing.add(new MissingField("travelPercent", TransparencyWeights.W_TRAVEL_PERCENT));
        }
        if (job.getTeamSize() == null) {
            missing.add(new MissingField("teamSize", TransparencyWeights.W_TEAM_SIZE));
        }
        if (!notBlank(job.getAsyncSync())) {
            missing.add(new MissingField("asyncSync", TransparencyWeights.W_ASYNC_SYNC));
        }
        if (!notBlank(job.getOncallExpectation())) {
            missing.add(new MissingField("oncallExpectation", TransparencyWeights.W_ONCALL));
        }
        if (!notBlank(job.getEngPmRatio())) {
            missing.add(new MissingField("engPmRatio", TransparencyWeights.W_ENG_PM_RATIO));
        }
        if (!notBlank(job.getEngProductRatio())) {
            missing.add(new MissingField("engProductRatio",
                TransparencyWeights.W_ENG_PRODUCT_RATIO));
        }
        if (job.getPrimaryStack() == null
                || job.getPrimaryStack().size() < TransparencyWeights.STACK_MIN_ITEMS) {
            missing.add(new MissingField("primaryStack", TransparencyWeights.W_PRIMARY_STACK));
        }
        if (job.getInterviewStagesCount() == null) {
            missing.add(new MissingField("interviewStagesCount",
                TransparencyWeights.W_INTERVIEW_STAGES));
        }
        if (job.getInterviewTotalHoursEstimate() == null) {
            missing.add(new MissingField("interviewTotalHoursEstimate",
                TransparencyWeights.W_INTERVIEW_HOURS));
        }
        if (job.getTakehome() == null) {
            missing.add(new MissingField("takehome", TransparencyWeights.W_TAKEHOME));
        } else if (Boolean.TRUE.equals(job.getTakehome()) && job.getTakehomeHours() == null) {
            missing.add(new MissingField("takehomeHours", TransparencyWeights.W_TAKEHOME_HOURS));
        }

        return missing.stream()
            .sorted(Comparator.comparingInt(MissingField::weight).reversed())
            .limit(3)
            .map(MissingField::name)
            .toList();
    }

    private record MissingField(String name, int weight) {}

    // ─────────── Disclosed-field count ─────────────────────────────────

    private int countDisclosedFields(JobPosting job, boolean compensationHidden) {
        int n = 0;
        if (compensationHidden
                || (job.getSalaryMin() != null && job.getSalaryMax() != null
                    && notBlank(job.getSalaryCurrency()))) n++;
        if (job.getEquityPctMin() != null && job.getEquityPctMax() != null) n++;
        if (job.getSigningBonusDisclosed() != null) n++;
        if (notBlank(job.getWorkRegime())) n++;
        if (job.getTimezoneOverlapHours() != null) n++;
        if (job.getTravelPercent() != null) n++;
        if (job.getTeamSize() != null) n++;
        if (notBlank(job.getAsyncSync())) n++;
        if (notBlank(job.getOncallExpectation())) n++;
        if (notBlank(job.getEngPmRatio())) n++;
        if (notBlank(job.getEngProductRatio())) n++;
        if (job.getPrimaryStack() != null
                && job.getPrimaryStack().size() >= TransparencyWeights.STACK_MIN_ITEMS) n++;
        if (job.getInterviewStagesCount() != null) n++;
        if (job.getInterviewTotalHoursEstimate() != null) n++;
        if (job.getTakehome() != null) {
            n++;
            if (Boolean.FALSE.equals(job.getTakehome()) || job.getTakehomeHours() != null) {
                n++;
            }
        }
        return n;
    }

    // ─────────── Helpers ───────────────────────────────────────────────

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static int percent(int earned, int denom) {
        if (denom <= 0) return 0;
        return roundHalfUp((earned * 100.0) / denom);
    }

    /** Half-up rounding so 79.5 → 80 (Transparent threshold inclusive). */
    static int roundHalfUp(double v) {
        return BigDecimal.valueOf(v).setScale(0, RoundingMode.HALF_UP).intValue();
    }
}
