package com.interviewme.aichat.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.CostEstimate;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Spec 043 — estimates the USD cost of an LLM call from the per-model list-price
 * table in {@link AiProperties#getPricing()}. Estimation only: production runs
 * through a Max-subscription proxy whose real marginal cost is ~0. Lookup is
 * lenient (case-insensitive, tolerant of provider prefixes / version suffixes).
 */
@Service
@Slf4j
public class LlmPricingService {

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000L);
    private static final MathContext MC = new MathContext(10, RoundingMode.HALF_UP);

    private final AiProperties aiProperties;

    public LlmPricingService(AiProperties aiProperties) {
        this.aiProperties = aiProperties;
    }

    public CostEstimate estimate(String model, int inputTokens, int outputTokens) {
        AiProperties.ModelPrice price = lookup(model);
        if (price == null) {
            log.debug("No pricing entry for model={}, cost estimate unavailable", model);
            return CostEstimate.unpriced(model);
        }
        BigDecimal in = BigDecimal.valueOf(Math.max(0, inputTokens))
            .multiply(BigDecimal.valueOf(price.getInputPerMillion()), MC)
            .divide(MILLION, MC);
        BigDecimal out = BigDecimal.valueOf(Math.max(0, outputTokens))
            .multiply(BigDecimal.valueOf(price.getOutputPerMillion()), MC)
            .divide(MILLION, MC);
        BigDecimal total = in.add(out, MC);
        return new CostEstimate(
            in.setScale(6, RoundingMode.HALF_UP),
            out.setScale(6, RoundingMode.HALF_UP),
            total.setScale(6, RoundingMode.HALF_UP),
            model,
            false);
    }

    /** Optional context window for utilization %; null when unknown. */
    public Integer contextWindow(String model) {
        AiProperties.ModelPrice price = lookup(model);
        return price != null ? price.getContextWindow() : null;
    }

    private AiProperties.ModelPrice lookup(String model) {
        if (model == null || model.isBlank()) return null;
        var pricing = aiProperties.getPricing();
        if (pricing == null || pricing.isEmpty()) return null;
        String key = model.trim().toLowerCase();
        // 1. exact (case-insensitive) match
        for (var e : pricing.entrySet()) {
            if (e.getKey().equalsIgnoreCase(key)) return e.getValue();
        }
        // 2. lenient: a configured key is a prefix of the model (or vice-versa),
        //    so "claude-sonnet-4" matches "claude-sonnet-4-6" and similar.
        for (var e : pricing.entrySet()) {
            String k = e.getKey().toLowerCase();
            if (key.startsWith(k) || k.startsWith(key)) return e.getValue();
        }
        return null;
    }
}
