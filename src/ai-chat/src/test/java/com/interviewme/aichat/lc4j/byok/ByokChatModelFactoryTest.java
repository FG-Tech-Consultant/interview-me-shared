package com.interviewme.aichat.lc4j.byok;

import com.interviewme.aichat.byok.ByokConnectionProbe;
import com.interviewme.aichat.byok.ByokModelSpec;
import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.lc4j.routing.UsageTrackingChatModelListener;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import com.interviewme.contract.OpenAiStubServer;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/** Spec 053 L-013 — BYOK model construction, the bounded cache, and that no key leaks. */
class ByokChatModelFactoryTest {

    private static final String KEY = "sk-synthetic-byok-secret-0001";

    @Test
    void buildsTheProviderModelForEachKind() {
        ChatModel openai = ByokChatModelFactory.create(ByokModelSpec.of("openai", null, "gpt-synthetic", KEY), List.of());
        ChatModel claude = ByokChatModelFactory.create(ByokModelSpec.of("claude", null, "claude-synthetic", KEY), List.of());
        ChatModel gemini = ByokChatModelFactory.create(ByokModelSpec.of("gemini", null, "gemini-synthetic", KEY), List.of());

        assertThat(openai).isInstanceOf(OpenAiChatModel.class);
        assertThat(openai.provider()).isEqualTo(ModelProvider.OPEN_AI);
        assertThat(openai.defaultRequestParameters().modelName()).isEqualTo("gpt-synthetic");
        assertThat(claude).isInstanceOf(AnthropicChatModel.class);
        assertThat(claude.defaultRequestParameters().modelName()).isEqualTo("claude-synthetic");
        assertThat(gemini).isInstanceOf(GoogleAiGeminiChatModel.class);
        assertThat(gemini.defaultRequestParameters().modelName()).isEqualTo("gemini-synthetic");
    }

    @Test
    void customOpenAi_callsTheCustomBaseUrl_withTheUsersKeyAndModel() {
        try (OpenAiStubServer stub = OpenAiStubServer.start()) {
            stub.enqueue(OpenAiStubServer.completion("OK", 5, 1, 6));
            ByokModelSpec spec = ByokModelSpec.of("custom-openai", stub.baseUrl(), "custom-synthetic", KEY);

            LlmResponse response = new ByokConnectionProbe().probe(spec, "Reply with exactly: OK", "ping", 8).response();

            assertThat(response.content()).isEqualTo("OK");
            assertThat(response.provider()).isEqualTo("custom-openai");
            assertThat(response.model()).isEqualTo("custom-synthetic");
            assertThat(stub.requestBodies()).hasSize(1);
            assertThat(stub.requestBodies().get(0)).contains("\"custom-synthetic\"").doesNotContain(KEY);
        }
    }

    @Test
    void customOpenAiWithoutBaseUrl_andUnknownProvider_areRejected() {
        assertThatThrownBy(() -> ByokChatModelFactory.create(ByokModelSpec.of("custom-openai", " ", "m", KEY), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ByokChatModelFactory.create(ByokModelSpec.of("nope", null, "m", KEY), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void providerLabelsMatchMain() {
        assertThat(ByokChatModelFactory.providerLabel(ByokModelSpec.of("openai", null, "m", KEY))).isEqualTo("openai");
        assertThat(ByokChatModelFactory.providerLabel(ByokModelSpec.of("custom-openai", "http://llm.invalid/v1", "m", KEY)))
                .isEqualTo("custom-openai");
        assertThat(ByokChatModelFactory.providerLabel(ByokModelSpec.of("claude", null, "m", KEY))).isEqualTo("claude");
        assertThat(ByokChatModelFactory.providerLabel(ByokModelSpec.of("gemini", null, "m", KEY))).isEqualTo("gemini");
    }

    @Test
    void cacheReusesByConfigHash_andRebuildsOnKeyRotation() {
        ByokModelCache cache = new ByokModelCache(new UsageTrackingChatModelListener(mock(LlmUsageTrackingService.class)));
        ByokModelSpec spec = ByokModelSpec.of("openai", null, "gpt-synthetic", KEY);

        ChatModel first = cache.get(spec);
        ChatModel again = cache.get(ByokModelSpec.of("openai", null, "gpt-synthetic", KEY));
        ChatModel rotated = cache.get(ByokModelSpec.of("openai", null, "gpt-synthetic", KEY + "-rotated"));

        assertThat(again).isSameAs(first);
        assertThat(rotated).isNotSameAs(first);
        assertThat(cache.size()).isEqualTo(2);
        assertThat(first.listeners()).hasSize(1);
        assertThat(ByokModelCache.MAX_ENTRIES).isEqualTo(200);
        assertThat(ByokModelCache.EXPIRE_MINUTES).isEqualTo(10);
    }

    @Test
    void noKeyMaterialInToStringOfSpecModelOrCache() {
        ByokModelSpec spec = ByokModelSpec.of("openai", null, "gpt-synthetic", KEY);
        ByokModelCache cache = new ByokModelCache(null);
        ChatModel model = cache.get(spec);

        assertThat(spec.toString()).doesNotContain(KEY);
        assertThat(spec.configHash()).doesNotContain(KEY);
        assertThat(model.toString()).doesNotContain(KEY);
        assertThat(cache.toString()).doesNotContain(KEY);
        for (String provider : List.of("claude", "gemini")) {
            assertThat(ByokChatModelFactory.create(ByokModelSpec.of(provider, null, "m", KEY), List.of()).toString())
                    .doesNotContain(KEY);
        }
    }

    @Test
    void probeTranslatesProviderFailuresIntoTheWebClientExceptionsTheUiCodesUse() {
        try (OpenAiStubServer stub = OpenAiStubServer.start()) {
            stub.enqueue(OpenAiStubServer.error(401, "authentication_error", "bad key"))
                .enqueue(OpenAiStubServer.error(404, "not_found_error", "no such model"))
                .enqueue(OpenAiStubServer.error(429, "rate_limit_error", "slow down"))
                .enqueue(OpenAiStubServer.error(500, "server_error", "boom"));
            ByokModelSpec spec = ByokModelSpec.of("custom-openai", stub.baseUrl(), "custom-synthetic", KEY);
            ByokConnectionProbe probe = new ByokConnectionProbe();

            assertThatThrownBy(() -> probe.probe(spec, "s", "ping", 8)).isInstanceOf(HttpClientErrorException.Unauthorized.class);
            assertThatThrownBy(() -> probe.probe(spec, "s", "ping", 8)).isInstanceOf(HttpClientErrorException.NotFound.class);
            assertThatThrownBy(() -> probe.probe(spec, "s", "ping", 8)).isInstanceOf(HttpClientErrorException.TooManyRequests.class);
            assertThatThrownBy(() -> probe.probe(spec, "s", "ping", 8)).isInstanceOf(HttpServerErrorException.class);
        }
        ByokModelSpec dead = ByokModelSpec.of("custom-openai", OpenAiStubServer.unreachableBaseUrl(), "m", KEY);
        assertThatThrownBy(() -> new ByokConnectionProbe().probe(dead, "s", "ping", 8))
                .isInstanceOf(ResourceAccessException.class);
    }
}
