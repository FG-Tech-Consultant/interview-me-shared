package com.interviewme.service;

/**
 * Spec 029 / Wave 32 — Reverse Fit Score weights table.
 *
 * <p>Single source of truth shared between
 * {@link JobTransparencyService} (in-memory pure-function compute) and any
 * future SQL CASE-expression specification used to filter jobs by
 * {@code minTransparency} at the DB level.
 *
 * <p>Weights sum to exactly 100. Triples (e.g. {@code salary_min/max/currency})
 * require ALL constituents non-null to count. Pairs require BOTH non-null.
 * Arrays (e.g. {@code primary_stack}) require ≥3 items to count.
 *
 * <p>{@code salary_publish=false} is treated as "hidden by employer":
 * the salary triple weight is removed from BOTH numerator and denominator,
 * and the remaining 80-pt base is renormalized to 100.
 */
final class TransparencyWeights {

    private TransparencyWeights() {}

    /** Score ≥ this value earns the "Transparent" badge. */
    static final int THRESHOLD = 80;

    /** Public TransparencyPanel renders only when ≥ this many fields disclosed. */
    static final int PUBLIC_PANEL_MIN_DISCLOSED_FIELDS = 6;

    // ── Compensation (35 pts) ──
    static final int W_SALARY_TRIPLE = 20;
    static final int W_EQUITY_PAIR = 8;
    static final int W_SIGNING_BONUS_DISCLOSED = 7;

    // ── Regime (15 pts) ──
    static final int W_WORK_REGIME = 7;
    static final int W_TIMEZONE_OVERLAP = 4;
    static final int W_TRAVEL_PERCENT = 4;

    // ── Culture (20 pts) ──
    static final int W_TEAM_SIZE = 5;
    static final int W_ASYNC_SYNC = 4;
    static final int W_ONCALL = 6;
    static final int W_ENG_PM_RATIO = 3;
    static final int W_ENG_PRODUCT_RATIO = 2;

    // ── Stack (10 pts) ──
    static final int W_PRIMARY_STACK = 10;
    static final int STACK_MIN_ITEMS = 3;

    // ── Process (20 pts) ──
    static final int W_INTERVIEW_STAGES = 6;
    static final int W_INTERVIEW_HOURS = 6;
    static final int W_TAKEHOME = 4;
    static final int W_TAKEHOME_HOURS = 4;

    // ── Per-category totals ──
    static final int CAT_TOTAL_COMPENSATION =
        W_SALARY_TRIPLE + W_EQUITY_PAIR + W_SIGNING_BONUS_DISCLOSED;
    static final int CAT_TOTAL_REGIME =
        W_WORK_REGIME + W_TIMEZONE_OVERLAP + W_TRAVEL_PERCENT;
    static final int CAT_TOTAL_CULTURE =
        W_TEAM_SIZE + W_ASYNC_SYNC + W_ONCALL + W_ENG_PM_RATIO + W_ENG_PRODUCT_RATIO;
    static final int CAT_TOTAL_STACK = W_PRIMARY_STACK;
    static final int CAT_TOTAL_PROCESS =
        W_INTERVIEW_STAGES + W_INTERVIEW_HOURS + W_TAKEHOME + W_TAKEHOME_HOURS;

    static final int TOTAL = CAT_TOTAL_COMPENSATION + CAT_TOTAL_REGIME
        + CAT_TOTAL_CULTURE + CAT_TOTAL_STACK + CAT_TOTAL_PROCESS; // = 100

    static {
        if (TOTAL != 100) {
            throw new IllegalStateException(
                "TransparencyWeights TOTAL must be 100; got " + TOTAL);
        }
    }
}
