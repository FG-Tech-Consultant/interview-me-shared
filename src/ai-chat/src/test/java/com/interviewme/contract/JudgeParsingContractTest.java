package com.interviewme.contract;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewme.contract.support.StructuredFixtures;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 053 REQ-006 — structured-output parsing of the RAGAS judge (Spec 050): the same
 * raw model reply yields the same JSON on every branch, and "no usable JSON" / "call
 * failed" are both {@code null} ("not measured"), never an empty result.
 */
class JudgeParsingContractTest {

    @Test
    void bareObject() {
        JsonNode node = StructuredFixtures.judge("{\"claims\": [\"a\", \"b\"]}");

        assertThat(node).isNotNull();
        assertThat(node.path("claims")).hasSize(2);
    }

    @Test
    void fencedObject() {
        JsonNode node = StructuredFixtures.judge("```json\n{\"verdicts\": [{\"index\": 0, \"verdict\": 1}]}\n```");

        assertThat(node).isNotNull();
        assertThat(node.path("verdicts").get(0).path("verdict").asInt()).isEqualTo(1);
    }

    @Test
    void proseWrappedObject() {
        JsonNode node = StructuredFixtures.judge("Sure! Here is my assessment:\n{\"claims\": [\"x\"]}\nAnything else?");

        assertThat(node).isNotNull();
        assertThat(node.path("claims").get(0).asText()).isEqualTo("x");
    }

    @Test
    void bracesInsideStringsDoNotEndTheObject() {
        JsonNode node = StructuredFixtures.judge("{\"claims\": [\"wrote a { in code\"], \"n\": 1} trailing }");

        assertThat(node).isNotNull();
        assertThat(node.path("claims").get(0).asText()).isEqualTo("wrote a { in code");
        assertThat(node.path("n").asInt()).isEqualTo(1);
    }

    @Test
    void topLevelArray() {
        JsonNode node = StructuredFixtures.judge("Result: [1, 0, 1]");

        assertThat(node).isNotNull();
        assertThat(node.isArray()).isTrue();
        assertThat(node).hasSize(3);
    }

    @Test
    void garbage_isNotMeasured() {
        assertThat(StructuredFixtures.judge("I am unable to grade this answer.")).isNull();
    }

    @Test
    void truncatedJson_isNotMeasured() {
        assertThat(StructuredFixtures.judge("{\"claims\": [\"a\", ")).isNull();
    }

    @Test
    void blankReply_isNotMeasured() {
        assertThat(StructuredFixtures.judge("   ")).isNull();
    }

    @Test
    void failedCall_isNotMeasured() {
        assertThat(StructuredFixtures.judge(null)).isNull();
    }
}
