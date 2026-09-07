package com.interviewme.aichat.dto;

import java.math.BigDecimal;

/**
 * Spec 043 — estimated USD cost of one LLM call at configured list prices.
 * {@code unpriced=true} means the model had no pricing entry, so the cost
 * figures are null and only token counts are meaningful.
 */
public record CostEstimate(
    BigDecimal inputUsd,
    BigDecimal outputUsd,
    BigDecimal totalUsd,
    String pricingModel,
    boolean unpriced
) {
    /** No pricing entry for the model — tokens known, cost unknown. */
    public static CostEstimate unpriced(String model) {
        return new CostEstimate(null, null, null, model, true);
    }
}
