package com.interviewme.aichat.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.service.LlmRouterService;
import com.interviewme.aichat.service.RagasEvaluationService;
import com.interviewme.aichat.springai.structured.ScriptedChatModel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Spec 050 — reply parsing.
 *
 * <p>The pre-050 judge parsed prose with a regex, so any wording the pattern missed
 * produced an empty score map that was indistinguishable from a clean result. These
 * cover the shapes models actually emit.
 *
 * <p>Spec 053 S-065 — {@link JudgeClient#parseJson} is main's parser (kept as the fallback);
 * the {@code askJson} cases run the same shapes through the Spring AI path
 * ({@code JudgeChatCalls}, {@code ChatClient.entity(..)}) over a scripted model.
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

    // ── Spring AI call path (askJson) ───────────────────────────────────────

    private static JsonNode ask(AiProperties props, ScriptedChatModel model, String provider) {
        LlmRouterService router = mock(LlmRouterService.class);
        if (provider == null) {
            when(router.chatClient(isNull(), isNull())).thenAnswer(inv -> model.client());
        } else {
            when(router.chatClient(eq(provider), isNull())).thenAnswer(inv -> model.client());
        }
        return new JudgeClient(router, props).askJson(7L, "Grade.", "Synthetic answer.");
    }

    @Test
    void askJson_bareFencedAndProseReplies_parseThroughTheFramework() {
        assertThat(ask(new AiProperties(), ScriptedChatModel.replying("{\"claims\": [\"a\"]}"), null)
                .path("claims")).hasSize(1);
        assertThat(ask(new AiProperties(), ScriptedChatModel.replying("```json\n{\"n\": 2}\n```"), null)
                .path("n").asInt()).isEqualTo(2);
        assertThat(ask(new AiProperties(), ScriptedChatModel.replying("Sure: {\"claims\": [\"x\"]} ok"), null)
                .path("claims").get(0).asText()).isEqualTo("x");
    }

    @Test
    void askJson_garbageOrFailure_isNotMeasured() {
        assertThat(ask(new AiProperties(), ScriptedChatModel.replying("no json here"), null)).isNull();
        assertThat(ask(new AiProperties(), ScriptedChatModel.replying("42"), null)).isNull();
        assertThat(ask(new AiProperties(),
                ScriptedChatModel.failing(new LlmUnavailableException("AI service temporarily unavailable")), null))
                .isNull();
    }

    @Test
    void askJson_tagsTheCallAndKeepsThePromptUnchanged() {
        ScriptedChatModel model = ScriptedChatModel.replying("{\"ok\": true}");
        ask(new AiProperties(), model, null);

        assertThat(model.calls()).singleElement().satisfies(c -> {
            assertThat(c.requestKind()).isEqualTo(RagasEvaluationService.REQUEST_KIND);
            assertThat(c.tenantId()).isEqualTo(7L);
            assertThat(c.userId()).isNull();
            assertThat(c.systemText()).isEqualTo("Grade.");
        });
        // No format instructions are appended: the judge prompts define the JSON shape.
        assertThat(model.modelPrompts().get(0).getUserMessage().getText()).isEqualTo("Synthetic answer.");
    }

    @Test
    void askJson_pinnedJudgeProviderAndModel() {
        AiProperties props = new AiProperties();
        props.getEval().setJudgeProvider("ollama");
        props.getEval().setJudgeModel("judge-model-x");
        ScriptedChatModel model = ScriptedChatModel.replying("{\"ok\": true}");

        assertThat(ask(props, model, "ollama")).isNotNull();
        assertThat(model.modelPrompts().get(0).getOptions().getModel()).isEqualTo("judge-model-x");
    }
}
