package com.interviewme.aichat.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.CostEstimate;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 043 — cost estimation math + lenient model lookup + unpriced fallback. */
class LlmPricingServiceTest {

    private LlmPricingService service(String modelKey, double in, double out) {
        AiProperties props = new AiProperties();
        AiProperties.ModelPrice mp = new AiProperties.ModelPrice();
        mp.setInputPerMillion(in);
        mp.setOutputPerMillion(out);
        mp.setContextWindow(200000);
        props.getPricing().put(modelKey, mp);
        return new LlmPricingService(props);
    }

    @Test
    void computesCostFromListPrices() {
        // $3/1M in, $15/1M out. 1000 in, 500 out → 0.003 + 0.0075 = 0.0105
        CostEstimate est = service("claude-sonnet-4", 3.0, 15.0)
            .estimate("claude-sonnet-4", 1000, 500);
        assertThat(est.unpriced()).isFalse();
        assertThat(est.inputUsd()).isEqualByComparingTo(new BigDecimal("0.003000"));
        assertThat(est.outputUsd()).isEqualByComparingTo(new BigDecimal("0.007500"));
        assertThat(est.totalUsd()).isEqualByComparingTo(new BigDecimal("0.010500"));
    }

    @Test
    void lenientPrefixMatchesVersionedModel() {
        // config key 'claude-sonnet-4' should price 'claude-sonnet-4-6'.
        CostEstimate est = service("claude-sonnet-4", 3.0, 15.0)
            .estimate("claude-sonnet-4-6", 1_000_000, 0);
        assertThat(est.unpriced()).isFalse();
        assertThat(est.totalUsd()).isEqualByComparingTo(new BigDecimal("3.000000"));
    }

    @Test
    void unknownModelIsUnpriced() {
        CostEstimate est = service("claude-sonnet-4", 3.0, 15.0)
            .estimate("some-other-model", 1000, 1000);
        assertThat(est.unpriced()).isTrue();
        assertThat(est.totalUsd()).isNull();
    }

    @Test
    void emptyPricingTableIsUnpriced() {
        CostEstimate est = new LlmPricingService(new AiProperties()).estimate("anything", 10, 10);
        assertThat(est.unpriced()).isTrue();
    }
}
