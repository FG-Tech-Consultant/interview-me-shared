package com.interviewme.dto.job;

import java.util.List;

/**
 * Spec 029 / Wave 32 — computed-on-read Reverse Fit Score badge.
 *
 * <p>NOT persisted; produced by {@code JobTransparencyService.compute()}
 * each time the public job DTO is built.
 *
 * @param score                       0–100 weighted percentage, half-up rounded.
 * @param isTransparent               {@code score >= 80}.
 * @param disclosedFieldCount         Number of disclosed fields (gates panel render).
 * @param categoryBreakdown           Per-category subscores (0–100 each).
 * @param hiddenByEmployerCategories  Categories the employer explicitly hid.
 * @param missingFieldHints           Up to 3 highest-weight missing field names.
 */
public record JobTransparencyBadge(
    int score,
    boolean isTransparent,
    int disclosedFieldCount,
    CategoryBreakdown categoryBreakdown,
    List<String> hiddenByEmployerCategories,
    List<String> missingFieldHints
) {

    public record CategoryBreakdown(
        int compensation,
        int regime,
        int culture,
        int stack,
        int process
    ) {
        public static CategoryBreakdown empty() {
            return new CategoryBreakdown(0, 0, 0, 0, 0);
        }
    }

    public static JobTransparencyBadge empty() {
        return new JobTransparencyBadge(
            0, false, 0,
            CategoryBreakdown.empty(),
            List.of(),
            List.of()
        );
    }
}
