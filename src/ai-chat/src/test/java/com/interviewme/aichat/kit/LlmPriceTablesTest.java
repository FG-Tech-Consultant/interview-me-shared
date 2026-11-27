package com.interviewme.aichat.kit;

import com.interviewme.aichat.config.AiProperties;
import io.github.fhgomes.fhgkit.llm.DefaultCostEstimator;
import io.github.fhgomes.fhgkit.llm.InMemoryPriceTable;
import io.github.fhgomes.fhgkit.llm.ModelPrice;
import io.github.fhgomes.fhgkit.llm.TokenUsage;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * fhg-kit alignment, wave 1 — the pricing bridge: {@code ai.pricing} → kit table,
 * exact lookup through the kit, Spec 043 prefix match as the fallback, unknown →
 * UNKNOWN_MODEL, context window preserved.
 */
class LlmPriceTablesTest {

    private static AiProperties props() {
        AiProperties props = new AiProperties();
        props.getPricing().put("claude-sonnet-5", price(3.00, 15.00, 1_000_000));
        props.getPricing().put("claude-sonnet-4", price(3.00, 15.00, 200_000));
        props.getPricing().put("claude-haiku-4", price(1.00, 5.00, 200_000));
        props.getPricing().put("qwen2.5", price(0.00, 0.00, 32_768));
        return props;
    }

    private static AiProperties.ModelPrice price(double in, double out, Integer contextWindow) {
        AiProperties.ModelPrice mp = new AiProperties.ModelPrice();
        mp.setInputPerMillion(in);
        mp.setOutputPerMillion(out);
        mp.setContextWindow(contextWindow);
        return mp;
    }

    @Test
    void from_keepsIdsPricesAndContextWindowAsConfigured() {
        InMemoryPriceTable table = LlmPriceTables.from(props());

        assertThat(table.size()).isEqualTo(4);
        assertThat(table.currency()).isEqualTo("USD");
        ModelPrice sonnet5 = table.lookup(LlmModelRefs.ofModel("claude-sonnet-5")).orElseThrow();
        assertThat(sonnet5.id()).isEqualTo("claude-sonnet-5");
        // BigDecimal.valueOf(double): "3.0", not the binary expansion of 3.00.
        assertThat(sonnet5.inputPerMtok()).isEqualByComparingTo("3.00");
        assertThat(sonnet5.outputPerMtok()).isEqualByComparingTo("15.00");
        assertThat(sonnet5.contextWindow()).isEqualTo(1_000_000);
        assertThat(sonnet5.aliases()).isEmpty();
    }

    @Test
    void from_emptyOrNullPricing_yieldsEmptyTable() {
        assertThat(LlmPriceTables.from(new AiProperties()).size()).isZero();
        AiProperties nullPricing = new AiProperties();
        nullPricing.setPricing(null);
        assertThat(LlmPriceTables.from(nullPricing).size()).isZero();
    }

    @Test
    void from_nonPositiveContextWindow_becomesUnknown() {
        AiProperties props = new AiProperties();
        props.getPricing().put("m", price(1, 1, 0));
        assertThat(LlmPriceTables.from(props).lookup(LlmModelRefs.ofModel("m")).orElseThrow().contextWindow())
            .isNull();
    }

    @Test
    void from_negativePrice_failsLoudlyNamingTheEntry() {
        AiProperties props = new AiProperties();
        props.getPricing().put("bad-model", price(-1, 1, null));
        assertThatThrownBy(() -> LlmPriceTables.from(props))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("bad-model");
    }

    @Test
    void from_keysDifferingOnlyInCase_failLoudly() {
        AiProperties props = new AiProperties();
        props.getPricing().put("Model-A", price(1, 1, null));
        props.getPricing().put("model-a", price(2, 2, null));
        assertThatThrownBy(() -> LlmPriceTables.from(props))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("model-a");
    }

    @Test
    void exactLookup_isCaseAndWhitespaceInsensitive_throughTheKit() {
        PrefixFallbackPriceTable table = new PrefixFallbackPriceTable(LlmPriceTables.from(props()));
        assertThat(table.lookup(LlmModelRefs.ofModel("  Claude-Sonnet-5 ")).map(ModelPrice::id))
            .contains("claude-sonnet-5");
        assertThat(table.lookup(LlmModelRefs.ofModel("qwen2.5")).map(ModelPrice::id)).contains("qwen2.5");
    }

    @Test
    void prefixFallback_configuredKeyIsPrefixOfRequestedModel() {
        PrefixFallbackPriceTable table = new PrefixFallbackPriceTable(LlmPriceTables.from(props()));
        // The kit alone says unknown ...
        assertThat(table.exact().lookup(LlmModelRefs.ofModel("claude-sonnet-4-6"))).isEmpty();
        // ... the Spec 043 fallback prices it off "claude-sonnet-4", context window included.
        Optional<ModelPrice> matched = table.lookup(LlmModelRefs.ofModel("claude-sonnet-4-6"));
        assertThat(matched.map(ModelPrice::id)).contains("claude-sonnet-4");
        assertThat(matched.map(ModelPrice::contextWindow)).contains(200_000);
    }

    @Test
    void prefixFallback_requestedModelIsPrefixOfConfiguredKey() {
        PrefixFallbackPriceTable table = new PrefixFallbackPriceTable(LlmPriceTables.from(props()));
        assertThat(table.lookup(LlmModelRefs.ofModel("claude-haiku")).map(ModelPrice::id))
            .contains("claude-haiku-4");
    }

    @Test
    void prefixFallback_exactMatchWinsOverAnEarlierPrefixCandidate() {
        // "claude-sonnet-5" is declared first and is NOT a prefix of "claude-sonnet-4";
        // but make sure declaration order never shadows an exact hit.
        AiProperties props = new AiProperties();
        props.getPricing().put("gpt", price(9, 9, null));
        props.getPricing().put("gpt-4o", price(1, 2, null));
        PrefixFallbackPriceTable table = new PrefixFallbackPriceTable(LlmPriceTables.from(props));
        assertThat(table.lookup(LlmModelRefs.ofModel("gpt-4o")).map(ModelPrice::id)).contains("gpt-4o");
        // A prefix-only hit still goes to the first declared candidate, as Spec 043 did.
        assertThat(table.lookup(LlmModelRefs.ofModel("gpt-4o-mini")).map(ModelPrice::id)).contains("gpt");
    }

    @Test
    void unknownModel_isEmptyAndEstimatesAsUnknownModel() {
        PrefixFallbackPriceTable table = new PrefixFallbackPriceTable(LlmPriceTables.from(props()));
        assertThat(table.lookup(LlmModelRefs.ofModel("mystery-model"))).isEmpty();

        var estimate = new DefaultCostEstimator(table)
            .estimate(LlmModelRefs.ofModel("mystery-model"), TokenUsage.exact(10, 10));
        assertThat(estimate.status()).isEqualTo(io.github.fhgomes.fhgkit.llm.CostEstimate.Status.UNKNOWN_MODEL);
        assertThat(estimate.total()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(estimate.pricedAs()).isNull();
    }

    @Test
    void modelRefs_blankPartsBecomeUnknownInsteadOfThrowing() {
        assertThat(LlmModelRefs.of(null, null).key()).isEqualTo("unknown/unknown");
        assertThat(LlmModelRefs.of(" ", "m").key()).isEqualTo("unknown/m");
        assertThat(LlmModelRefs.of("openai", "claude-sonnet-5").key()).isEqualTo("openai/claude-sonnet-5");
    }
}
