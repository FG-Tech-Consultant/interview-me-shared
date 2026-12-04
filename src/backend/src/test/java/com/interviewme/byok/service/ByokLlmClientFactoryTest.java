package com.interviewme.byok.service;

import com.interviewme.aichat.client.LlmClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ByokLlmClientFactoryTest {

    private final ByokLlmClientFactory factory =
        new ByokLlmClientFactory(new ByokBaseUrlPolicy(ByokBaseUrlPolicy.DEFAULT_ALLOWED_HOSTS));

    @ParameterizedTest
    @ValueSource(strings = {
        "http://host.docker.internal:3457/v1",
        "http://127.0.0.1",
        "http://169.254.169.254",
        "http://100.100.10.10:8081",
        "https://100.64.0.1/v1"
    })
    void customOpenAi_rejectsInternalAddresses(String url) {
        assertThatThrownBy(() -> factory.build("custom-openai", "m", url, "sk-test"))
            .isInstanceOf(ByokBaseUrlNotAllowedException.class);
    }

    @Test
    void customOpenAi_rejectsMissingBaseUrl() {
        assertThatThrownBy(() -> factory.build("custom-openai", "m", null, "sk-test"))
            .isInstanceOf(ByokBaseUrlNotAllowedException.class);
    }

    @Test
    void customOpenAi_acceptsAllowListedHttpsHost() {
        LlmClient client = factory.build("custom-openai", "meta-llama/Llama-3-8b", "https://api.together.xyz/v1", "sk-test");
        assertThat(client.getProvider()).isEqualTo("custom-openai");
        assertThat(client.getModel()).isEqualTo("meta-llama/Llama-3-8b");
    }

    @Test
    void builtInProviders_ignoreCustomBaseUrl() {
        LlmClient client = factory.build("openai", "gpt-4o-mini", "http://127.0.0.1", "sk-test");
        assertThat(client.getProvider()).isEqualTo("openai");
    }

    @Test
    void unknownProvider_throws() {
        assertThatThrownBy(() -> factory.build("ollama", "m", null, "k"))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
