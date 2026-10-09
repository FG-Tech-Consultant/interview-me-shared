package com.interviewme.aichat.lc4j.model;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry.Provider;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry.ProviderInfo;
import com.interviewme.aichat.lc4j.routing.UsageTrackingChatModelListener;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Spec 053 L-004 (C1/C2) — one conditional bean per built-in provider, with the SAME
 * conditions main's {@code OpenAiLlmClient} / {@code ClaudeLlmClient} / {@code GeminiLlmClient} /
 * {@code OllamaLlmClient} components had, plus the registry that merges them with
 * {@code ai.extra-providers.*}.
 *
 * <p>Declaration order = registry order = {@code getAvailableProviders()} order (claude, gemini,
 * ollama, openai — main's component-scan order).
 *
 * <p>The beans are {@link Provider} records, not bare {@code ChatModel}s: the RAG query router on
 * this branch still declares its own {@code OllamaChatModel} bean, and later work packages build
 * AiServices — a second family of {@code ChatModel} beans would make by-type injection ambiguous.
 */
@Configuration
@Slf4j
public class ChatModelRegistryConfig {

    @Bean
    @ConditionalOnProperty(name = "ai.claude.api-key")
    public Provider claudeChatProvider(AiProperties ai, UsageTrackingChatModelListener usage) {
        AiProperties.ClaudeConfig c = ai.getClaude();
        return new Provider(new ProviderInfo("claude", c.getBaseUrl(), c.getChatModel()),
                ProviderModelFactory.anthropic(c.getBaseUrl(), c.getApiKey(), c.getChatModel(), listeners(usage)));
    }

    @Bean
    @ConditionalOnProperty(name = "ai.gemini.api-key")
    public Provider geminiChatProvider(AiProperties ai, UsageTrackingChatModelListener usage) {
        AiProperties.GeminiConfig c = ai.getGemini();
        return new Provider(new ProviderInfo("gemini", c.getBaseUrl(), c.getChatModel()),
                ProviderModelFactory.gemini(c.getBaseUrl(), c.getApiKey(), c.getChatModel(), listeners(usage)));
    }

    @Bean
    @ConditionalOnProperty(name = "ai.ollama.base-url")
    public Provider ollamaChatProvider(AiProperties ai, UsageTrackingChatModelListener usage) {
        AiProperties.OllamaConfig c = ai.getOllama();
        log.info("Ollama chat model base-url={} model={}", c.getBaseUrl(), c.getChatModel());
        return new Provider(new ProviderInfo("ollama", c.getBaseUrl(), c.getChatModel()),
                ProviderModelFactory.ollama(c.getBaseUrl(), c.getChatModel(), listeners(usage)));
    }

    /** The claude-proxy in every environment: {@code ai.openai.base-url} = {@code http://host.docker.internal:3457/v1}. */
    @Bean
    @ConditionalOnProperty(name = "ai.openai.api-key")
    public Provider openaiChatProvider(AiProperties ai, UsageTrackingChatModelListener usage) {
        AiProperties.OpenAiConfig c = ai.getOpenai();
        return new Provider(new ProviderInfo("openai", c.getBaseUrl(), c.getChatModel()),
                ProviderModelFactory.openAi(c.getBaseUrl(), c.getApiKey(), c.getChatModel(), listeners(usage)));
    }

    @Bean
    public ChatModelRegistry chatModelRegistry(ObjectProvider<Provider> builtIns, AiProperties ai,
                                               UsageTrackingChatModelListener usage) {
        return build(builtIns.orderedStream().toList(), ai, usage);
    }

    /**
     * Merges the built-ins with {@code ai.extra-providers.*} (one OpenAI-compatible model each).
     * Extra providers with a blank base-url are skipped; a name collision keeps the built-in.
     */
    public static ChatModelRegistry build(List<Provider> builtIns, AiProperties ai, ChatModelListener usage) {
        List<Provider> all = new ArrayList<>(builtIns);
        Set<String> taken = builtIns.stream().map(Provider::name).collect(Collectors.toSet());
        ai.getExtraProviders().forEach((name, cfg) -> {
            if (cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) {
                log.info("Extra LLM provider '{}' skipped (no base-url configured)", name);
                return;
            }
            if (taken.contains(name)) {
                log.warn("Extra LLM provider '{}' collides with a built-in client — keeping the built-in", name);
                return;
            }
            String model = cfg.getChatModel() != null ? cfg.getChatModel() : "default";
            all.add(new Provider(new ProviderInfo(name, cfg.getBaseUrl(), model),
                    ProviderModelFactory.openAi(cfg.getBaseUrl(), cfg.getApiKey(), model, listeners(usage))));
            taken.add(name);
            log.info("Extra LLM provider '{}' registered baseUrl={} model={}", name, cfg.getBaseUrl(), model);
        });
        return new ChatModelRegistry(all);
    }

    private static List<ChatModelListener> listeners(ChatModelListener usage) {
        return usage == null ? List.of() : List.of(usage);
    }
}
