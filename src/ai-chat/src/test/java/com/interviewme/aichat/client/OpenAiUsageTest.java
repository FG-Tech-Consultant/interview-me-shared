package com.interviewme.aichat.client;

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

    // ── Spec 053 S-013: the Spring AI overload normalise(Usage, Prompt) ──

    private static final org.springframework.ai.chat.prompt.Prompt PROMPT_800 = new org.springframework.ai.chat.prompt.Prompt(List.of(
        new org.springframework.ai.chat.messages.SystemMessage("a".repeat(400)),
        new org.springframework.ai.chat.messages.UserMessage("b".repeat(400))));

    @Test
    void usageOverload_replacesImplausiblySmallPromptTokens() {
        OpenAiUsage.Tokens tokens = OpenAiUsage.normalise(
            new org.springframework.ai.chat.metadata.DefaultUsage(2, 40, 42), PROMPT_800);

        assertThat(tokens.promptTokens()).isEqualTo(200);
        assertThat(tokens.completionTokens()).isEqualTo(40);
        assertThat(tokens.totalTokens()).isEqualTo(240);
    }

    @Test
    void usageOverload_keepsPlausibleCounts() {
        OpenAiUsage.Tokens tokens = OpenAiUsage.normalise(
            new org.springframework.ai.chat.metadata.DefaultUsage(190, 10, 200), PROMPT_800);

        assertThat(tokens.promptTokens()).isEqualTo(190);
        assertThat(tokens.completionTokens()).isEqualTo(10);
        assertThat(tokens.totalTokens()).isEqualTo(200);
    }

    @Test
    void usageOverload_totalOnly_countsAsCompletion_andEmptyUsageEstimates() {
        OpenAiUsage.Tokens totalOnly = OpenAiUsage.normalise(
            new org.springframework.ai.chat.metadata.DefaultUsage(null, null, 42), PROMPT_800);
        assertThat(totalOnly.promptTokens()).isEqualTo(200);
        assertThat(totalOnly.completionTokens()).isEqualTo(42);
        assertThat(totalOnly.totalTokens()).isEqualTo(242);

        OpenAiUsage.Tokens empty = OpenAiUsage.normalise(new org.springframework.ai.chat.metadata.EmptyUsage(), PROMPT_800);
        assertThat(empty.promptTokens()).isEqualTo(200);
        assertThat(empty.completionTokens()).isZero();
        assertThat(empty.totalTokens()).isEqualTo(200);

        OpenAiUsage.Tokens nothing = OpenAiUsage.normalise(null, PROMPT_800);
        assertThat(nothing.totalTokens()).isEqualTo(200);
    }

    @Test
    void usageOverload_matchesTheMapOverload() {
        OpenAiUsage.Tokens viaMap = OpenAiUsage.from(Map.of(
            "prompt_tokens", 50_000, "completion_tokens", 4, "total_tokens", 50_004),
            List.of(Map.of("role", "system", "content", "a".repeat(400)),
                Map.of("role", "user", "content", "b".repeat(400))));
        OpenAiUsage.Tokens viaUsage = OpenAiUsage.normalise(
            new org.springframework.ai.chat.metadata.DefaultUsage(50_000, 4, 50_004), PROMPT_800);

        assertThat(viaUsage).isEqualTo(viaMap);
    }
}
