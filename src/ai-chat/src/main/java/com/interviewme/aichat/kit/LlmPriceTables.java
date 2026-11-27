package com.interviewme.aichat.kit;

import com.interviewme.aichat.config.AiProperties;
import io.github.fhgomes.fhgkit.llm.InMemoryPriceTable;
import io.github.fhgomes.fhgkit.llm.ModelPrice;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Builds the kit {@link InMemoryPriceTable} from {@link AiProperties#getPricing()}
 * ({@code ai.pricing.<model>.input-per-million} etc. in application.yml).
 *
 * <p>Translation is 1:1 with what {@code LlmPricingService} used to read directly:
 * <ul>
 *   <li>the map key is the price id, verbatim (no aliases yet — wave 2);</li>
 *   <li>{@code double} list prices become {@link BigDecimal} via
 *       {@link BigDecimal#valueOf(double)}, the same conversion the pre-kit
 *       arithmetic applied, so {@code 3.00} is {@code 3.0} and not a binary
 *       expansion;</li>
 *   <li>{@code contextWindow} rides along (a non-positive value, which the kit
 *       rejects, becomes {@code null} = unknown).</li>
 * </ul>
 *
 * <p>The table has no currency / source / as-of in the properties; the constants
 * below are the kit's required provenance and are never rendered to a client.
 *
 * <p>What the kit validates and the old code did not: a negative list price and
 * two keys that differ only in case now fail bean construction with an
 * {@link IllegalStateException} naming the entry. Both were latent misconfigurations
 * (the first priced calls negative, the second silently let the first key win).
 */
public final class LlmPriceTables {

    public static final String CURRENCY = "USD";
    public static final String SOURCE = "ai.pricing (application.yml list prices)";

    private LlmPriceTables() {
    }

    public static InMemoryPriceTable from(AiProperties properties) {
        Map<String, AiProperties.ModelPrice> pricing = properties.getPricing();
        List<ModelPrice> prices = new ArrayList<>();
        if (pricing != null) {
            for (Map.Entry<String, AiProperties.ModelPrice> entry : pricing.entrySet()) {
                prices.add(toPrice(entry.getKey(), entry.getValue()));
            }
        }
        try {
            return new InMemoryPriceTable(prices, CURRENCY, SOURCE, LocalDate.EPOCH);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("ai.pricing: " + e.getMessage(), e);
        }
    }

    static ModelPrice toPrice(String id, AiProperties.ModelPrice price) {
        if (price == null) {
            throw new IllegalStateException("ai.pricing entry '" + id + "' has no prices");
        }
        Integer contextWindow = price.getContextWindow();
        if (contextWindow != null && contextWindow <= 0) {
            contextWindow = null;
        }
        try {
            return new ModelPrice(id, Set.of(),
                BigDecimal.valueOf(price.getInputPerMillion()),
                BigDecimal.valueOf(price.getOutputPerMillion()),
                contextWindow);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("ai.pricing entry '" + id + "': " + e.getMessage(), e);
        }
    }
}
