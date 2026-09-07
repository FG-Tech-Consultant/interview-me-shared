package com.interviewme.aichat.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.service.LlmRouterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Spec 050 — reply parsing.
 *
 * <p>The pre-050 judge parsed prose with a regex, so any wording the pattern missed
 * produced an empty score map that was indistinguishable from a clean result. These
 * cover the shapes models actually emit.
 */
class JudgeClientTest {

    private JudgeClient client;

    @BeforeEach
    void setUp() {
        client = new JudgeClient(mock(LlmRouterService.class), new AiProperties());
    }

    @Test
    void parsesBareJsonObject() {
        JsonNode node = client.parseJson("{\"claims\": [\"a\", \"b\"]}");
        assertThat(node).isNotNull();
        assertThat(node.path("claims")).hasSize(2);
    }

    @Test
    void parsesJsonWrappedInAFencedCodeBlock() {
        JsonNode node = client.parseJson("""
            ```json
            {"verdicts": [{"index": 0, "verdict": 1}]}
            ```""");
        assertThat(node).isNotNull();
        assertThat(node.path("verdicts").get(0).path("verdict").asInt()).isEqualTo(1);
    }

    @Test
    void parsesJsonSurroundedByProse() {
        JsonNode node = client.parseJson(
            "Sure! Here is my assessment:\n{\"claims\": [\"x\"]}\nLet me know if you need more.");
        assertThat(node).isNotNull();
        assertThat(node.path("claims").get(0).asText()).isEqualTo("x");
    }

    /** Braces inside string values must not end the balanced scan early. */
    @Test
    void parsesJsonContainingBracesInsideStrings() {
        JsonNode node = client.parseJson("{\"claims\": [\"he wrote a { in the code\"]}");
        assertThat(node).isNotNull();
        assertThat(node.path("claims").get(0).asText()).isEqualTo("he wrote a { in the code");
    }

    @Test
    void parsesJsonContainingEscapedQuotes() {
        JsonNode node = client.parseJson("{\"claims\": [\"he said \\\"hello\\\" loudly\"]}");
        assertThat(node).isNotNull();
        assertThat(node.path("claims").get(0).asText()).isEqualTo("he said \"hello\" loudly");
    }

    /** A truncated reply is unparseable, and must be null rather than half a grading. */
    @Test
    void returnsNullForTruncatedJson() {
        assertThat(client.parseJson("{\"claims\": [\"a\", \"b\"")).isNull();
    }

    @Test
    void returnsNullForProseWithoutJson() {
        assertThat(client.parseJson("The answer looks quite good to me, about 0.9.")).isNull();
    }

    @Test
    void returnsNullForNullOrBlank() {
        assertThat(client.parseJson(null)).isNull();
        assertThat(client.parseJson("   ")).isNull();
    }

    @Test
    void judgeModelIsNullWhenNotPinned() {
        assertThat(client.judgeModel()).isNull();
    }

    @Test
    void judgeModelReflectsConfiguration() {
        AiProperties props = new AiProperties();
        props.getEval().setJudgeModel("claude-haiku-4-5");
        JudgeClient pinned = new JudgeClient(mock(LlmRouterService.class), props);
        assertThat(pinned.judgeModel()).isEqualTo("claude-haiku-4-5");
    }
}
