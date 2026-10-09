package com.interviewme.config;

import com.interviewme.springai.chat.SpringAiProfileChatEngine;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Spec 053 C-009 — the engine seam counts as an LLM entry point via its interface name. */
class LlmResilienceContractValidatorTypeMatchTest {

    @Test
    void engineImplementationMatchesThroughItsInterface() {
        assertThat(LlmResilienceContractValidator.LLM_TYPES).contains("ProfileChatEngine");
        assertThat(LlmResilienceContractValidator.isLlmType(SpringAiProfileChatEngine.class)).isTrue();
    }

    @Test
    void unrelatedTypesDoNotMatch() {
        assertThat(LlmResilienceContractValidator.isLlmType(String.class)).isFalse();
    }
}
