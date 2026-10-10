package com.interviewme.aichat.byok;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ByokModelSpecTest {

    @Test
    void toStringNeverContainsTheKey() {
        ByokModelSpec spec = ByokModelSpec.of("openai", null, "gpt-test", "sk-synthetic-secret");
        assertThat(spec.toString()).doesNotContain("sk-synthetic-secret").contains("apiKey=***");
        assertThat(spec.configHash()).doesNotContain("sk-synthetic-secret").hasSize(16);
    }

    @Test
    void configHashIsStableAndKeySensitive() {
        String a = ByokModelSpec.of("openai", null, "gpt-test", "key-a").configHash();
        assertThat(ByokModelSpec.of("openai", null, "gpt-test", "key-a").configHash()).isEqualTo(a);
        assertThat(ByokModelSpec.of("openai", null, "gpt-test", "key-b").configHash()).isNotEqualTo(a);
        assertThat(ByokModelSpec.of("openai", null, "gpt-other", "key-a").configHash()).isNotEqualTo(a);
    }

    @Test
    void factoryRejectsUnknownProvider() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                com.interviewme.aichat.lc4j.byok.ByokChatModelFactory.create(
                        ByokModelSpec.of("nope", null, "m", "k"), java.util.List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nullKeyStaysNull() {
        // Pre-053 the factory received the key as given; a null must not become "".
        assertThat(ByokModelSpec.of("openai", null, "m", null).apiKeyAsString()).isNull();
    }

    @Test
    void preflightThrowsWhatBuildThrows() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                com.interviewme.aichat.lc4j.byok.ByokChatModelFactory.create(
                        ByokModelSpec.of("custom-openai", " ", "m", "k"), java.util.List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        com.interviewme.aichat.lc4j.byok.ByokChatModelFactory.create(ByokModelSpec.of("openai", null, "m", "k"),
                java.util.List.of());
    }
}
