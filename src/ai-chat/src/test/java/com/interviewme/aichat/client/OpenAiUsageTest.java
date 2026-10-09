package com.interviewme.aichat.client;

import dev.langchain4j.data.message.AiMessage;
import dev.langchain4j.data.message.SystemMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.output.TokenUsage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OpenAiUsageTest {

    @Test
    void replacesImplausiblySmallPromptTokensWithEstimate() {
        List<Map<String, String>> messages = List.of(
            Map.of("role", "system", "content", "a".repeat(400)),
            Map.of("role", "user", "content", "b".repeat(400))
        );

        OpenAiUsage.Tokens tokens = OpenAiUsage.from(Map.of(
            "prompt_tokens", 2,
            "completion_tokens", 40,
            "total_tokens", 42
        ), messages);

        assertThat(tokens.promptTokens()).isEqualTo(200);
        assertThat(tokens.completionTokens()).isEqualTo(40);
        assertThat(tokens.totalTokens()).isEqualTo(240);
    }

    @Test
    void keepsProviderPromptTokensWhenTheyArePlausible() {
        List<Map<String, String>> messages = List.of(
            Map.of("role", "system", "content", "a".repeat(400))
        );

        OpenAiUsage.Tokens tokens = OpenAiUsage.from(Map.of(
            "prompt_tokens", 90,
            "completion_tokens", 10,
            "total_tokens", 100
        ), messages);

        assertThat(tokens.promptTokens()).isEqualTo(90);
        assertThat(tokens.completionTokens()).isEqualTo(10);
        assertThat(tokens.totalTokens()).isEqualTo(100);
    }

    @Test
    void replacesCacheInflatedPromptTokensWithEstimate() {
        List<Map<String, String>> messages = List.of(
            Map.of("role", "user", "content", "a".repeat(400))
        );

        OpenAiUsage.Tokens tokens = OpenAiUsage.from(Map.of(
            "prompt_tokens", 50_000,
            "completion_tokens", 4,
            "total_tokens", 50_004
        ), messages);

        assertThat(tokens.promptTokens()).isEqualTo(100);
        assertThat(tokens.completionTokens()).isEqualTo(4);
        assertThat(tokens.totalTokens()).isEqualTo(104);
    }

    // ── Spec 053 L-013: the TokenUsage / ChatRequest overload (LangChain4j branch) ──

    private static final ChatRequest REQUEST = ChatRequest.builder()
        .messages(SystemMessage.from("a".repeat(400)), UserMessage.from("b".repeat(400)))
        .build();

    @Test
    void tokenUsage_replacesImplausiblySmallPromptTokensWithEstimate() {
        OpenAiUsage.Tokens tokens = OpenAiUsage.normalise(new TokenUsage(2, 40, 42), REQUEST);

        assertThat(tokens).isEqualTo(new OpenAiUsage.Tokens(200, 40, 240));
    }

    @Test
    void tokenUsage_keepsPlausibleProviderFigures() {
        OpenAiUsage.Tokens tokens = OpenAiUsage.normalise(new TokenUsage(190, 10, 200), REQUEST);

        assertThat(tokens).isEqualTo(new OpenAiUsage.Tokens(190, 10, 200));
    }

    @Test
    void tokenUsage_replacesCacheInflatedPromptTokens() {
        OpenAiUsage.Tokens tokens = OpenAiUsage.normalise(new TokenUsage(50_000, 4, 50_004), REQUEST);

        assertThat(tokens).isEqualTo(new OpenAiUsage.Tokens(200, 4, 204));
    }

    @Test
    void tokenUsage_missingUsageEstimatesThePromptSide() {
        assertThat(OpenAiUsage.normalise(null, REQUEST)).isEqualTo(new OpenAiUsage.Tokens(200, 0, 200));
    }

    @Test
    void tokenUsage_totalOnlyCountsAsCompletion() {
        assertThat(OpenAiUsage.normalise(new TokenUsage(null, null, 42), REQUEST))
            .isEqualTo(new OpenAiUsage.Tokens(200, 42, 242));
    }

    @Test
    void tokenUsage_estimateCountsEveryMessageKind_andMatchesTheMapOverload() {
        ChatRequest withHistory = ChatRequest.builder()
            .messages(SystemMessage.from("a".repeat(100)), UserMessage.from("b".repeat(100)),
                AiMessage.from("c".repeat(100)), UserMessage.from("d".repeat(100)))
            .build();
        List<Map<String, String>> wire = List.of(
            Map.of("role", "system", "content", "a".repeat(100)),
            Map.of("role", "user", "content", "b".repeat(100)),
            Map.of("role", "assistant", "content", "c".repeat(100)),
            Map.of("role", "user", "content", "d".repeat(100)));

        OpenAiUsage.Tokens viaTokenUsage = OpenAiUsage.normalise(new TokenUsage(1, 7, 8), withHistory);
        OpenAiUsage.Tokens viaMap = OpenAiUsage.from(
            Map.of("prompt_tokens", 1, "completion_tokens", 7, "total_tokens", 8), wire);

        assertThat(viaTokenUsage).isEqualTo(viaMap).isEqualTo(new OpenAiUsage.Tokens(100, 7, 107));
    }
}
