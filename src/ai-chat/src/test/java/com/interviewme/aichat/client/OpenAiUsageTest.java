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
}
