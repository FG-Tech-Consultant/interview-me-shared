package com.interviewme.aichat.service;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.dto.CostEstimate;
import com.interviewme.aichat.kit.LlmModelRefs;
import io.github.fhgomes.fhgkit.llm.TokenUsage;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 043 — cost estimation math + lenient model lookup + unpriced fallback.
 * fhg-kit alignment (wave 1) adds the before/after pins: the kit's arithmetic must
 * reproduce the pre-kit numbers to the precision the column stores (NUMERIC 14,8).
 */
class LlmPricingServiceTest {

    private LlmPricingService service(String modelKey, double in, double out) {
        AiProperties props = new AiProperties();
        props.getPricing().put(modelKey, price(in, out, 200000));
        return new LlmPricingService(props);
    }

    private static AiProperties.ModelPrice price(double in, double out, Integer contextWindow) {
        AiProperties.ModelPrice mp = new AiProperties.ModelPrice();
        mp.setInputPerMillion(in);
        mp.setOutputPerMillion(out);
        mp.setContextWindow(contextWindow);
        return mp;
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
        assertThat(est.pricingModel()).isEqualTo("claude-sonnet-4");
    }

    @Test
    void lenientPrefixMatchesVersionedModel() {
        // config key 'claude-sonnet-4' should price 'claude-sonnet-4-6'.
        CostEstimate est = service("claude-sonnet-4", 3.0, 15.0)
            .estimate("claude-sonnet-4-6", 1_000_000, 0);
        assertThat(est.unpriced()).isFalse();
        assertThat(est.totalUsd()).isEqualByComparingTo(new BigDecimal("3.000000"));
        // Wave 1: pricingModel names the price entry that was APPLIED (kit pricedAs),
        // not the requested id — before it echoed "claude-sonnet-4-6".
        assertThat(est.pricingModel()).isEqualTo("claude-sonnet-4");
    }

    @Test
    void unknownModelIsUnpriced() {
        CostEstimate est = service("claude-sonnet-4", 3.0, 15.0)
            .estimate("some-other-model", 1000, 1000);
        assertThat(est.unpriced()).isTrue();
        assertThat(est.totalUsd()).isNull();
        assertThat(est.pricingModel()).isEqualTo("some-other-model");
    }

    @Test
    void emptyPricingTableIsUnpriced() {
        CostEstimate est = new LlmPricingService(new AiProperties()).estimate("anything", 10, 10);
        assertThat(est.unpriced()).isTrue();
    }

    @Test
    void blankModelIsUnpriced() {
        LlmPricingService service = service("claude-sonnet-4", 3.0, 15.0);
        assertThat(service.estimate(null, 10, 10).unpriced()).isTrue();
        assertThat(service.estimate("  ", 10, 10).unpriced()).isTrue();
        assertThat(service.contextWindow(null)).isNull();
    }

    @Test
    void negativeTokensAreClampedToZero() {
        CostEstimate est = service("claude-sonnet-4", 3.0, 15.0).estimate("claude-sonnet-4", -5, 1000);
        assertThat(est.inputUsd()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(est.outputUsd()).isEqualByComparingTo(new BigDecimal("0.015000"));
    }

    @Test
    void contextWindowFollowsTheSameLookup() {
        LlmPricingService service = service("claude-sonnet-4", 3.0, 15.0);
        assertThat(service.contextWindow("claude-sonnet-4")).isEqualTo(200000);
        assertThat(service.contextWindow("CLAUDE-SONNET-4-6")).isEqualTo(200000); // prefix fallback
        assertThat(service.contextWindow("mystery")).isNull();
    }

    @Test
    void kitEstimate_isWhatTheDtoIsDerivedFrom() {
        LlmPricingService service = service("claude-sonnet-4", 3.0, 15.0);
        var kit = service.estimate(LlmModelRefs.of("openai", "claude-sonnet-4"), TokenUsage.exact(1000, 500));
        assertThat(kit.isKnown()).isTrue();
        assertThat(kit.pricedAs()).isEqualTo("claude-sonnet-4");
        assertThat(kit.currency()).isEqualTo("USD");
        assertThat(LlmPricingService.toDto("claude-sonnet-4", kit))
            .isEqualTo(service.estimate("claude-sonnet-4", 1000, 500));
    }

    // ---- fhg-kit alignment, wave 1: before/after pins -------------------------

    /** The pre-kit arithmetic of Spec 043, verbatim, so the parity claim has a reference. */
    private static BigDecimal[] legacy(double in, double out, int inputTokens, int outputTokens) {
        MathContext mc = new MathContext(10, RoundingMode.HALF_UP);
        BigDecimal million = BigDecimal.valueOf(1_000_000L);
        BigDecimal i = BigDecimal.valueOf(Math.max(0, inputTokens))
            .multiply(BigDecimal.valueOf(in), mc).divide(million, mc);
        BigDecimal o = BigDecimal.valueOf(Math.max(0, outputTokens))
            .multiply(BigDecimal.valueOf(out), mc).divide(million, mc);
        BigDecimal t = i.add(o, mc);
        return new BigDecimal[] {
            i.setScale(6, RoundingMode.HALF_UP),
            o.setScale(6, RoundingMode.HALF_UP),
            t.setScale(6, RoundingMode.HALF_UP)};
    }

    @Test
    void pin_claudeSonnet5_sameNumbersBeforeAndAfterTheKit() {
        // application.yml: claude-sonnet-5 = 3.00 / 15.00. 1234 in, 567 out.
        // Before (Spec 043 arithmetic): 0.003702 / 0.008505 / 0.012207.
        CostEstimate est = service("claude-sonnet-5", 3.00, 15.00).estimate("claude-sonnet-5", 1234, 567);
        assertThat(est.inputUsd()).isEqualByComparingTo(new BigDecimal("0.003702"));
        assertThat(est.outputUsd()).isEqualByComparingTo(new BigDecimal("0.008505"));
        assertThat(est.totalUsd()).isEqualByComparingTo(new BigDecimal("0.012207"));
        assertThat(est.inputUsd().scale()).isEqualTo(6);
        BigDecimal[] before = legacy(3.00, 15.00, 1234, 567);
        assertThat(est.inputUsd()).isEqualByComparingTo(before[0]);
        assertThat(est.outputUsd()).isEqualByComparingTo(before[1]);
        assertThat(est.totalUsd()).isEqualByComparingTo(before[2]);
    }

    @Test
    void pin_subMicroDollarCallsRoundTheSameWayAsBefore() {
        // 1 input token at $0.15/M is $0.00000015: both before and after round to 0.000000
        // at scale 6 — the column (NUMERIC 14,8) receives the same value.
        CostEstimate est = service("tiny", 0.15, 0.60).estimate("tiny", 1, 1);
        BigDecimal[] before = legacy(0.15, 0.60, 1, 1);
        assertThat(est.inputUsd()).isEqualByComparingTo(before[0]).isEqualByComparingTo("0.000000");
        assertThat(est.outputUsd()).isEqualByComparingTo(before[1]).isEqualByComparingTo("0.000001");
        assertThat(est.totalUsd()).isEqualByComparingTo(before[2]);
    }

    @Test
    void parity_shippedRateCard_identicalToTheLastDecimal() {
        // application.yml prices are whole dollars per million (3/15, 5/25, 1/5, 0/0):
        // price × tokens / 1e6 has at most six decimals, so neither side ever rounds
        // and every row the ledger has written so far is reproduced exactly.
        double[][] rates = {{3.00, 15.00}, {5.00, 25.00}, {1.00, 5.00}, {0.00, 0.00}};
        int[] tokens = {0, 1, 7, 33, 999, 1000, 1234, 4567, 99_999, 123_456, 1_000_000, 1_234_567, 9_999_999};
        for (double[] rate : rates) {
            LlmPricingService service = service("m", rate[0], rate[1]);
            for (int in : tokens) {
                for (int out : tokens) {
                    CostEstimate est = service.estimate("m", in, out);
                    BigDecimal[] before = legacy(rate[0], rate[1], in, out);
                    String at = "rate=" + rate[0] + "/" + rate[1] + " in=" + in + " out=" + out;
                    assertThat(est.inputUsd()).as(at).isEqualByComparingTo(before[0]);
                    assertThat(est.outputUsd()).as(at).isEqualByComparingTo(before[1]);
                    assertThat(est.totalUsd()).as(at).isEqualByComparingTo(before[2]);
                }
            }
        }
    }

    @Test
    void parity_centLevelPrices_partsIdentical_totalWithinOneMicroDollar() {
        // Prices with cents (not in the shipped card) leave 7-8 decimal residues. The
        // parts round identically; the TOTAL may differ by 0.000001 because the kit
        // sums the rounded parts (total == in + out always holds) while Spec 043 rounded
        // the unrounded sum once. Documented in docs/ai/port-ledger.md; kit result kept.
        double[][] rates = {{0.15, 0.60}, {0.075, 0.30}, {2.50, 10.00}};
        int[] tokens = {0, 1, 7, 33, 999, 1000, 1234, 4567, 99_999, 123_456, 1_000_000, 1_234_567, 9_999_999};
        BigDecimal microDollar = new BigDecimal("0.000001");
        for (double[] rate : rates) {
            LlmPricingService service = service("m", rate[0], rate[1]);
            for (int in : tokens) {
                for (int out : tokens) {
                    CostEstimate est = service.estimate("m", in, out);
                    BigDecimal[] before = legacy(rate[0], rate[1], in, out);
                    String at = "rate=" + rate[0] + "/" + rate[1] + " in=" + in + " out=" + out;
                    assertThat(est.inputUsd()).as(at).isEqualByComparingTo(before[0]);
                    assertThat(est.outputUsd()).as(at).isEqualByComparingTo(before[1]);
                    assertThat(est.totalUsd()).as(at).isEqualByComparingTo(est.inputUsd().add(est.outputUsd()));
                    assertThat(est.totalUsd().subtract(before[2]).abs()).as(at).isLessThanOrEqualTo(microDollar);
                }
            }
        }
    }

    @Test
    void pin_theOneKnownDivergence_totalIsSumOfRoundedParts() {
        // 1 token at $0.15/M = 0.00000015 → 0.000000; 999 tokens at $0.60/M = 0.0005994 → 0.000599.
        // Before: round(0.00059955) = 0.000600. Now: 0.000000 + 0.000599 = 0.000599.
        CostEstimate est = service("tiny", 0.15, 0.60).estimate("tiny", 1, 999);
        assertThat(legacy(0.15, 0.60, 1, 999)[2]).isEqualByComparingTo("0.000600");
        assertThat(est.totalUsd()).isEqualByComparingTo("0.000599");
    }
}
