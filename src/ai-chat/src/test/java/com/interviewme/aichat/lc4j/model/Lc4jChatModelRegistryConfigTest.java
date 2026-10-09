package com.interviewme.aichat.lc4j.model;

import com.interviewme.aichat.client.EmbeddingClient;
import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.lc4j.embedding.EmbeddingModelConfig;
import com.interviewme.aichat.lc4j.routing.UsageTrackingChatModelListener;
import com.interviewme.aichat.service.LlmUsageTrackingService;
import dev.langchain4j.model.ModelProvider;
import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.model.ollama.OllamaChatModel;
import dev.langchain4j.model.ollama.OllamaEmbeddingModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import dev.langchain4j.model.openai.OpenAiEmbeddingModel;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Spec 053 L-013 — provider models and the embedding model appear exactly under main's
 * conditions (no DataSource, no Docker: an {@link ApplicationContextRunner} over the two configs).
 */
class Lc4jChatModelRegistryConfigTest {

    @Configuration
    @EnableConfigurationProperties(AiProperties.class)
    static class Props {
    }

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(Props.class, ChatModelRegistryConfig.class, EmbeddingModelConfig.class)
            .withBean(UsageTrackingChatModelListener.class,
                    () -> new UsageTrackingChatModelListener(mock(LlmUsageTrackingService.class)));

    @Test
    void noKeys_noProviderBeans_emptyRegistry_noEmbedding() {
        runner.run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx).doesNotHaveBean(ChatModelRegistry.Provider.class);
            assertThat(ctx).doesNotHaveBean(ChatModel.class);
            assertThat(ctx.getBean(ChatModelRegistry.class).providerNames()).isEmpty();
            assertThat(ctx).doesNotHaveBean(EmbeddingModel.class);
            assertThat(ctx).doesNotHaveBean(EmbeddingClient.class);
        });
    }

    @Test
    void openAiKey_registersTheClaudeProxyModel_withItsBaseUrl() {
        runner.withPropertyValues("ai.openai.api-key=not-needed",
                        "ai.openai.base-url=http://proxy.invalid:3457/v1",
                        "ai.openai.chat-model=claude-sonnet-synthetic")
                .run(ctx -> {
                    ChatModelRegistry registry = ctx.getBean(ChatModelRegistry.class);
                    assertThat(registry.providerNames()).containsExactly("openai");
                    assertThat(registry.get("openai")).isInstanceOf(OpenAiChatModel.class);
                    assertThat(registry.get("openai").provider()).isEqualTo(ModelProvider.OPEN_AI);
                    assertThat(registry.get("openai").listeners()).hasSize(1)
                            .first().isInstanceOf(UsageTrackingChatModelListener.class);
                    assertThat(registry.info("openai")).isEqualTo(new ChatModelRegistry.ProviderInfo(
                            "openai", "http://proxy.invalid:3457/v1", "claude-sonnet-synthetic"));
                    // OpenAI embeddings follow the same key (provider not forced to ollama)
                    assertThat(ctx.getBean(EmbeddingModel.class)).isInstanceOf(OpenAiEmbeddingModel.class);
                    assertThat(ctx).hasSingleBean(EmbeddingClient.class);
                });
    }

    @Test
    void everyProvider_inMainsOrder_builtInsWinOverExtras() {
        runner.withPropertyValues(
                        "ai.claude.api-key=synthetic-claude",
                        "ai.gemini.api-key=synthetic-gemini",
                        "ai.ollama.base-url=http://ollama.invalid:11434",
                        "ai.openai.api-key=synthetic-openai",
                        "ai.embedding.provider=ollama",
                        "ai.extra-providers.codex.base-url=http://codex.invalid:3458/v1",
                        "ai.extra-providers.codex.chat-model=codex-synthetic",
                        "ai.extra-providers.openai.base-url=http://shadow.invalid/v1",
                        "ai.extra-providers.blank.chat-model=unused")
                .run(ctx -> {
                    ChatModelRegistry registry = ctx.getBean(ChatModelRegistry.class);
                    assertThat(registry.providerNames()).containsExactly("claude", "gemini", "ollama", "openai", "codex");
                    assertThat(registry.get("claude")).isInstanceOf(AnthropicChatModel.class);
                    assertThat(registry.get("gemini")).isInstanceOf(GoogleAiGeminiChatModel.class);
                    assertThat(registry.get("ollama")).isInstanceOf(OllamaChatModel.class);
                    assertThat(registry.get("codex")).isInstanceOf(OpenAiChatModel.class);
                    assertThat(registry.info("openai").baseUrl()).isNotEqualTo("http://shadow.invalid/v1");
                    assertThat(registry.info("codex").model()).isEqualTo("codex-synthetic");
                    assertThat(registry.has("blank")).isFalse();
                    // embedding.provider=ollama → Ollama embeddings even though an OpenAI key is set
                    assertThat(ctx.getBean(EmbeddingModel.class)).isInstanceOf(OllamaEmbeddingModel.class);
                    assertThat(ctx).hasSingleBean(EmbeddingClient.class);
                    // no raw ChatModel beans: providers are published as Provider records only
                    assertThat(ctx).doesNotHaveBean(ChatModel.class);
                });
    }

    @Test
    void extraProviderWithoutModel_usesDefaultModelName() {
        runner.withPropertyValues("ai.extra-providers.codex.base-url=http://codex.invalid:3458/v1")
                .run(ctx -> assertThat(ctx.getBean(ChatModelRegistry.class).info("codex").model()).isEqualTo("default"));
    }
}
