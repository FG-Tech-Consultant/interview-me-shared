package com.interviewme.aichat.eval;

import com.interviewme.aichat.exception.LlmUnavailableException;
import com.interviewme.aichat.lc4j.fake.FakeChatModel;
import com.interviewme.aichat.lc4j.routing.LlmCallContext;
import com.interviewme.aichat.lc4j.structured.ScriptedChatModel;
import com.interviewme.aichat.service.RagasEvaluationService;
import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.response.ChatResponse;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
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

    // ── Spec 053 L-065: the LangChain4j call path (JudgeAssistant over the router's model) ──

    @Test
    void askJson_parsesTheReplyOfTheJudgeAssistant() {
        ScriptedChatModel model = ScriptedChatModel.replying("Sure:\n{\"claims\": [\"x\"]}");
        JudgeClient judge = new JudgeClient(routerReturning(model), new AiProperties());

        JsonNode node = judge.askJson(1L, "Grade the answer.", "ANSWER:\nCandidate Alpha writes Java.");

        assertThat(node).isNotNull();
        assertThat(node.path("claims").get(0).asText()).isEqualTo("x");
        assertThat(model.lastRequest().messages()).hasSize(2);
        assertThat(model.lastRequest().messages().get(0)).isInstanceOf(SystemMessage.class);
        assertThat(((SystemMessage) model.lastRequest().messages().get(0)).text()).isEqualTo("Grade the answer.");
        // String return type: no format instructions, no response_format.
        assertThat(((UserMessage) model.lastRequest().messages().get(1)).singleText())
                .isEqualTo("ANSWER:\nCandidate Alpha writes Java.");
        assertThat(model.lastRequest().responseFormat()).isNull();
    }

    @Test
    void askJson_sendsBracesInThePromptsVerbatim() {
        ScriptedChatModel model = ScriptedChatModel.replying("[1, 0]");
        JudgeClient judge = new JudgeClient(routerReturning(model), new AiProperties());

        JsonNode node = judge.askJson(1L, "Reply as {\"verdicts\": [..]} — {{not a variable}}", "code: {{x}} and {y}");

        assertThat(node).isNotNull();
        assertThat(((SystemMessage) model.lastRequest().messages().get(0)).text())
                .isEqualTo("Reply as {\"verdicts\": [..]} — {{not a variable}}");
        assertThat(((UserMessage) model.lastRequest().messages().get(1)).singleText()).isEqualTo("code: {{x}} and {y}");
    }

    @Test
    void askJson_usesThePinnedJudgeProviderAndModel() {
        AiProperties props = new AiProperties();
        props.getEval().setJudgeProvider("judge-provider");
        props.getEval().setJudgeModel("judge-model");
        LlmRouterService router = mock(LlmRouterService.class);
        when(router.chatModel("judge-provider", "judge-model")).thenReturn(ScriptedChatModel.replying("{\"n\": 1}"));

        JsonNode node = new JudgeClient(router, props).askJson(1L, "Grade.", "Answer.");

        assertThat(node.path("n").asInt()).isEqualTo(1);
        verify(router).chatModel("judge-provider", "judge-model");
    }

    @Test
    void askJson_attributesTheCallToRagasEval() {
        AtomicReference<LlmCallContext> seen = new AtomicReference<>();
        ChatModel model = new ChatModel() {
            @Override
            public ChatResponse doChat(ChatRequest request) {
                seen.set(LlmCallContext.current());
                return ChatResponse.builder().aiMessage(AiMessage.from("{}")).build();
            }
        };
        JudgeClient judge = new JudgeClient(routerReturning(model), new AiProperties());

        judge.askJson(42L, "Grade.", "Answer.");

        assertThat(seen.get()).isNotNull();
        assertThat(seen.get().tenantId()).isEqualTo(42L);
        assertThat(seen.get().userId()).isNull();
        assertThat(seen.get().requestKind()).isEqualTo(RagasEvaluationService.REQUEST_KIND);
        assertThat(LlmCallContext.current()).isNull();
    }

    @Test
    void askJson_failedCallIsNotMeasured() {
        JudgeClient judge = new JudgeClient(
                routerReturning(ScriptedChatModel.failing(new LlmUnavailableException("down"))), new AiProperties());

        assertThat(judge.askJson(1L, "Grade.", "Answer.")).isNull();
    }

    @Test
    void askJson_fakeHarnessGarbageIsParsedLikeMain() {
        // FakeChatModel (no harness selection = OK) answers FAKE_OK_RESPONSE: no JSON → not measured.
        JudgeClient judge = new JudgeClient(routerReturning(new FakeChatModel(List.of())), new AiProperties());

        assertThat(judge.askJson(1L, "Grade.", "Answer.")).isNull();
    }

    private static LlmRouterService routerReturning(ChatModel model) {
        LlmRouterService router = mock(LlmRouterService.class);
        when(router.chatModel(nullable(String.class), nullable(String.class))).thenReturn(model);
        return router;
    }
}
