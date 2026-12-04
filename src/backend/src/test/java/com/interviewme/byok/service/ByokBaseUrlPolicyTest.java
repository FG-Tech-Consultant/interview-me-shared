package com.interviewme.byok.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ByokBaseUrlPolicyTest {

    private final ByokBaseUrlPolicy policy = new ByokBaseUrlPolicy(ByokBaseUrlPolicy.DEFAULT_ALLOWED_HOSTS);

    @ParameterizedTest
    @ValueSource(strings = {
        "https://api.together.xyz/v1",
        "https://api.openai.com/v1",
        "https://API.GROQ.COM/openai/v1",
        "https://openrouter.ai/api/v1",
        "https://api.deepseek.com:443/v1"
    })
    void acceptsAllowListedHttpsHosts(String url) {
        assertThat(policy.validate(url)).isEqualTo(url);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "http://host.docker.internal:3457/v1",
        "https://host.docker.internal:3457/v1",
        "http://127.0.0.1/v1",
        "https://127.0.0.1/v1",
        "http://localhost:3456/v1",
        "http://169.254.169.254/latest/meta-data",
        "http://100.100.10.10:8081/v1",
        "https://100.64.0.1/v1",
        "https://10.0.0.5/v1",
        "https://192.168.1.10/v1",
        "https://[::1]/v1",
        "http://claude-proxy:3457/v1",
        "http://api.together.xyz/v1",
        "https://api.together.xyz:8443/v1",
        "https://user:pass@api.together.xyz/v1",
        "https://api.together.xyz.evil.com/v1",
        "https://evil.com/v1",
        "ftp://api.together.xyz/v1",
        "not a url",
        ""
    })
    void rejectsEverythingElse(String url) {
        assertThatThrownBy(() -> policy.validate(url))
            .isInstanceOf(ByokBaseUrlNotAllowedException.class);
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> policy.validate(null))
            .isInstanceOf(ByokBaseUrlNotAllowedException.class);
    }

    @Test
    void csvConfigOverridesDefaults() {
        ByokBaseUrlPolicy custom = new ByokBaseUrlPolicy(" api.example.com , ");
        assertThat(custom.allowedHosts()).containsExactly("api.example.com");
        assertThat(custom.validate("https://api.example.com/v1")).isEqualTo("https://api.example.com/v1");
        assertThatThrownBy(() -> custom.validate("https://api.openai.com/v1"))
            .isInstanceOf(ByokBaseUrlNotAllowedException.class);
    }

    @Test
    void blankCsvFallsBackToDefaults() {
        assertThat(new ByokBaseUrlPolicy("").allowedHosts())
            .containsExactlyInAnyOrderElementsOf(ByokBaseUrlPolicy.DEFAULT_ALLOWED_HOSTS);
    }

    @Test
    void listConstructorNormalizesCase() {
        assertThat(new ByokBaseUrlPolicy(List.of("API.Mistral.AI")).allowedHosts()).containsExactly("api.mistral.ai");
    }
}
