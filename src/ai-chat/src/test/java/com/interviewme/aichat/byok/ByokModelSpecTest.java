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
}
