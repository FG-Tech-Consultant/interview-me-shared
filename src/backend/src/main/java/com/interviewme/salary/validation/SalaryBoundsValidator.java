package com.interviewme.salary.validation;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Wave 31 — per-country sanity ceilings for monthly compensation.
 *
 * <p>Defends the {@code /suggest-salary} flow against LLM hallucinations
 * (e.g., "Junior gets BRL 500,000/month"). Defaults are documented in
 * spec 023 §5.5; values are loaded from {@code application.yml} via
 * {@code salary.sanity-ceiling.<iso2>=<int>} so they can be tuned per
 * environment without a code change.
 *
 * <p>Currency-agnostic: the ceiling is interpreted in the same currency
 * the LLM returned (which is itself validated against the country via
 * the currency-by-country map in the wizard / prompt). For unknown
 * countries we fall back to {@code default} (USD-equivalent budget).
 */
@Component
public class SalaryBoundsValidator {

    private final Map<String, Integer> ceilings;
    private final int defaultCeiling;

    public SalaryBoundsValidator(
            @Value("#{${salary.sanity-ceiling:{:}}}") Map<String, Integer> ceilings) {
        Map<String, Integer> mutable = new HashMap<>(ceilings == null ? Map.of() : ceilings);
        // Defensive defaults if config is missing.
        mutable.putIfAbsent("BR", 200_000);
        mutable.putIfAbsent("US", 80_000);
        mutable.putIfAbsent("GB", 60_000);
        mutable.putIfAbsent("CA", 80_000);
        mutable.putIfAbsent("DE", 50_000);
        mutable.putIfAbsent("PT", 25_000);
        mutable.putIfAbsent("IN", 1_000_000);
        this.defaultCeiling = mutable.getOrDefault("default", 50_000);
        this.ceilings = Map.copyOf(mutable);
    }

    /** Country-aware ceiling. Unknown ISO2 → {@code default} bucket. */
    public boolean withinSanity(int max, String iso2) {
        if (max <= 0) return false;
        Integer ceiling = (iso2 != null) ? ceilings.get(iso2.toUpperCase()) : null;
        int effective = (ceiling != null) ? ceiling : defaultCeiling;
        return max <= effective;
    }

    /** Test seam — exposes the currently-loaded ceiling map. */
    public Set<Map.Entry<String, Integer>> entries() {
        return ceilings.entrySet();
    }
}
