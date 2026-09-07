package com.interviewme.aichat.telemetry;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 050 — prompt template identity. */
class PromptHashTest {

    @Test
    void sameTemplateAlwaysHashesToTheSameValue() {
        assertThat(PromptHash.of("You are a helpful assistant."))
            .isEqualTo(PromptHash.of("You are a helpful assistant."));
    }

    @Test
    void differentTemplatesHashDifferently() {
        assertThat(PromptHash.of("prompt A")).isNotEqualTo(PromptHash.of("prompt B"));
    }

    /** Even a whitespace-only edit is a new revision — it can change model behaviour. */
    @Test
    void whitespaceChangesProduceANewRevision() {
        assertThat(PromptHash.of("line one\nline two"))
            .isNotEqualTo(PromptHash.of("line one\n\nline two"));
    }

    @Test
    void hashIsTheConfiguredLengthAndLowercaseHex() {
        String hash = PromptHash.of("anything");
        assertThat(hash).hasSize(PromptHash.LENGTH).matches("[0-9a-f]+");
    }

    /**
     * Null means "unknown revision". Hashing the empty string instead would give every
     * unknown row one shared, meaningless bucket that looks like a real revision.
     */
    @Test
    void blankInputIsUnknownRatherThanHashed() {
        assertThat(PromptHash.of(null)).isNull();
        assertThat(PromptHash.of("")).isNull();
        assertThat(PromptHash.of("   ")).isNull();
    }

    @Test
    void hashIsStableAcrossUnicodeContent() {
        assertThat(PromptHash.of("olá — açúcar")).isEqualTo(PromptHash.of("olá — açúcar"));
        assertThat(PromptHash.of("olá")).isNotEqualTo(PromptHash.of("ola"));
    }
}
