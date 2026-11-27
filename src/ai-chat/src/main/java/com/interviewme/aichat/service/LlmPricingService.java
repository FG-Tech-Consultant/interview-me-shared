package com.interviewme.aichat.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.kit.LlmModelRefs;
import com.interviewme.aichat.kit.LlmPriceTables;
import com.interviewme.aichat.kit.PrefixFallbackPriceTable;
import io.github.fhgomes.fhgkit.llm.CostEstimator;
import io.github.fhgomes.fhgkit.llm.DefaultCostEstimator;
import io.github.fhgomes.fhgkit.llm.ModelPrice;
import io.github.fhgomes.fhgkit.llm.ModelRef;
import io.github.fhgomes.fhgkit.llm.PriceTable;
import io.github.fhgomes.fhgkit.llm.TokenUsage;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Spec 043 — estimates the USD cost of an LLM call from the per-model list-price
 * table in {@link AiProperties#getPricing()}. Estimation only: production runs
 * through a Max-subscription proxy whose real marginal cost is ~0.
 *
 * <p>fhg-kit alignment (wave 1): the arithmetic is the kit's
 * {@link DefaultCostEstimator} (per-million, {@code BigDecimal}, scale 6,
 * {@code HALF_UP} — the same rounding this class applied before) over a kit
 * {@code InMemoryPriceTable} built from the same properties. Lookup semantics are
 * unchanged: exact (case-insensitive) match first, and only when the kit answers
 * UNKNOWN_MODEL the Spec 043 lenient prefix match via {@link PrefixFallbackPriceTable}
 * (deprecated — wave 2 replaces it with explicit aliases in {@code ai.pricing}).
 *
 * <p>Public API is unchanged for the existing callers ({@code ChatService},
 * {@code LlmTelemetryService}, {@code RagAuditService}); the kit-typed
 * {@link #estimate(ModelRef, TokenUsage)} is what {@code LlmUsageTrackingService}
 * puts on the {@code AiUsageEvent}.
 */
@Service
@Slf4j
public class LlmPricingService {

    private final PriceTable priceTable;
    private final CostEstimator costEstimator;

    public LlmPricingService(AiProperties aiProperties) {
        this.priceTable = new PrefixFallbackPriceTable(LlmPriceTables.from(aiProperties));
        this.costEstimator = new DefaultCostEstimator(priceTable);
        log.info("LLM pricing table loaded: {}", priceTable);
    }

    /** Kit-typed estimate: what goes onto the {@code AiUsageEvent}. */
    public io.github.fhgomes.fhgkit.llm.CostEstimate estimate(ModelRef model, TokenUsage tokens) {
        return costEstimator.estimate(model, tokens);
    }

    /** Spec 043 API — negative token counts are clamped to zero, as before. */
    public CostEstimate estimate(String model, int inputTokens, int outputTokens) {
        if (model == null || model.isBlank()) {
            return CostEstimate.unpriced(model);
        }
        io.github.fhgomes.fhgkit.llm.CostEstimate estimate = estimate(
            LlmModelRefs.ofModel(model),
            TokenUsage.exact(Math.max(0, inputTokens), Math.max(0, outputTokens)));
        if (!estimate.isKnown()) {
            log.debug("No pricing entry for model={}, cost estimate unavailable", model);
        }
        return toDto(model, estimate);
    }

    /** Optional context window for utilization %; null when unknown. */
    public Integer contextWindow(String model) {
        if (model == null || model.isBlank()) {
            return null;
        }
        return priceTable.lookup(LlmModelRefs.ofModel(model)).map(ModelPrice::contextWindow).orElse(null);
    }

    /** The table behind the estimates (exact + prefix fallback); exposed for tests and diagnostics. */
    public PriceTable priceTable() {
        return priceTable;
    }

    /**
     * Kit → Spec 043 DTO. {@code pricingModel} is the price entry that was applied
     * ({@code pricedAs}); when nothing was applied it echoes the requested model, as
     * {@link CostEstimate#unpriced(String)} always did.
     */
    public static CostEstimate toDto(String requestedModel, io.github.fhgomes.fhgkit.llm.CostEstimate estimate) {
        if (estimate == null || !estimate.isKnown()) {
            return CostEstimate.unpriced(requestedModel);
        }
        String pricedAs = estimate.pricedAs() != null ? estimate.pricedAs() : requestedModel;
        return new CostEstimate(estimate.input(), estimate.output(), estimate.total(), pricedAs, false);
    }
}
