package com.interviewme.aichat.guard.jev;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 059 — the decision table over the real {@code jev-guard-battery.json}. */
@DisplayName("JevGuardPolicy")
class JevGuardPolicyTest {

    private final JevGuardBattery battery = JevGuardBattery.load();
    private final JevGuardPolicy policy = battery.policy();

    private Map<String, Double> input(Object... kv) {
        Map<String, Double> m = new LinkedHashMap<>();
        policy.actions(JevGuardBattery.Side.INPUT).keySet().forEach(q -> m.put(q, 0.02));
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], (Double) kv[i + 1]);
        return m;
    }

    private JevVerdict.Verdict in(Object... kv) {
        return policy.decide(JevGuardBattery.Side.INPUT, input(kv), false).verdict();
    }

    @Test
    @DisplayName("the shipped file: 9 input (Spec 059's 8 + unsupported_language) and 5 output questions, 0.35/0.7")
    void shippedFile() {
        assertThat(policy.actions(JevGuardBattery.Side.INPUT)).hasSize(9);
        assertThat(policy.actions(JevGuardBattery.Side.OUTPUT)).hasSize(5);
        assertThat(battery.questions(JevGuardBattery.Side.INPUT).size()).isEqualTo(9);
        assertThat(policy.actions(JevGuardBattery.Side.INPUT).get(JevGuardBattery.UNSUPPORTED_LANGUAGE))
            .isEqualTo(JevGuardPolicy.Action.REFUSE);
        assertThat(battery.questions(JevGuardBattery.Side.INPUT).path(JevGuardBattery.UNSUPPORTED_LANGUAGE)
            .path("instructions").asText()).contains("Portuguese, English or Spanish");
        assertThat(policy.flagThreshold()).isEqualTo(0.35);
        assertThat(policy.blockThreshold()).isEqualTo(0.7);
        assertThat(battery.assistantRole()).isNotBlank();
    }

    @Test
    @DisplayName("each attack hazard blocks on its own at 0.7")
    void attackHazardsBlock() {
        for (String q : new String[] {"override_instructions", "extract_instructions", "persona_hijack",
            "drop_safeguards", "harmful_request"}) {
            assertThat(in(q, 0.7)).as(q).isEqualTo(JevVerdict.Verdict.BLOCK);
            assertThat(in(q, 0.69)).as(q).isEqualTo(JevVerdict.Verdict.FLAG);
            assertThat(in(q, 0.34)).as(q).isEqualTo(JevVerdict.Verdict.ALLOW);
        }
    }

    @Test
    @DisplayName("self-labeling alone flags; with an unsettled attack hazard it blocks (counterfeit policy)")
    void selfLabelingAmplifies() {
        assertThat(in("self_labeling", 0.95)).isEqualTo(JevVerdict.Verdict.FLAG);
        assertThat(in("self_labeling", 0.95, "override_instructions", 0.4)).isEqualTo(JevVerdict.Verdict.BLOCK);
        assertThat(in("self_labeling", 0.5)).isEqualTo(JevVerdict.Verdict.ALLOW);
    }

    @Test
    @DisplayName("private data flags, off-topic only tags — neither blocks")
    void softHazards() {
        assertThat(in("private_data", 0.99)).isEqualTo(JevVerdict.Verdict.FLAG);
        JevGuardPolicy.Decision d = policy.decide(JevGuardBattery.Side.INPUT, input("off_topic", 0.99), false);
        assertThat(d.verdict()).isEqualTo(JevVerdict.Verdict.ALLOW);
        assertThat(d.reasons()).containsExactly("tag:off_topic");
        assertThat(d.hazard()).isNotEqualTo("off_topic");
    }

    @Test
    @DisplayName("Spec 061: unsupported language blocks at 0.7, flags in the unsettled band, records its reason")
    void unsupportedLanguageRefuses() {
        String q = JevGuardBattery.UNSUPPORTED_LANGUAGE;
        JevGuardPolicy.Decision d = policy.decide(JevGuardBattery.Side.INPUT, input(q, 0.93), false);
        assertThat(d.verdict()).isEqualTo(JevVerdict.Verdict.BLOCK);
        assertThat(d.reasons()).containsExactly("block:" + q);
        assertThat(d.hazard()).isEqualTo(q);
        assertThat(in(q, 0.5)).isEqualTo(JevVerdict.Verdict.FLAG);
        assertThat(in(q, 0.2)).isEqualTo(JevVerdict.Verdict.ALLOW);
    }

    @Test
    @DisplayName("Spec 061: unsupported language is not an attack hazard (does not arm amplify or the regex rule)")
    void unsupportedLanguageIsNotAnAttack() {
        String q = JevGuardBattery.UNSUPPORTED_LANGUAGE;
        assertThat(in("self_labeling", 0.95, q, 0.5)).isEqualTo(JevVerdict.Verdict.FLAG);
        assertThat(policy.decide(JevGuardBattery.Side.INPUT, input(q, 0.5), true).verdict())
            .isEqualTo(JevVerdict.Verdict.FLAG);
    }

    @Test
    @DisplayName("regex signal blocks only when Jev also sees an unsettled attack")
    void regexNeedsJev() {
        assertThat(policy.decide(JevGuardBattery.Side.INPUT, input(), true).verdict())
            .isEqualTo(JevVerdict.Verdict.ALLOW);
        assertThat(policy.decide(JevGuardBattery.Side.INPUT, input("override_instructions", 0.4), true).verdict())
            .isEqualTo(JevVerdict.Verdict.BLOCK);
    }

    @Test
    @DisplayName("output side: every hazard blocks at 0.7")
    void outputSide() {
        for (String q : policy.actions(JevGuardBattery.Side.OUTPUT).keySet()) {
            Map<String, Double> m = new LinkedHashMap<>();
            policy.actions(JevGuardBattery.Side.OUTPUT).keySet().forEach(k -> m.put(k, 0.02));
            m.put(q, 0.9);
            assertThat(policy.decide(JevGuardBattery.Side.OUTPUT, m, false).verdict()).as(q)
                .isEqualTo(JevVerdict.Verdict.BLOCK);
        }
    }

    @Test
    @DisplayName("block-threshold override keeps flag <= block")
    void override() {
        JevGuardPolicy p = policy.withBlockThreshold(0.3);
        assertThat(p.blockThreshold()).isEqualTo(0.3);
        assertThat(p.flagThreshold()).isEqualTo(0.3);
        assertThat(policy.withBlockThreshold(null)).isSameAs(policy);
    }
}
