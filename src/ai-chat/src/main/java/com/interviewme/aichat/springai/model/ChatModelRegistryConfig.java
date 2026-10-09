package com.interviewme.aichat.springai.model;

import com.interviewme.aichat.config.AiProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Spec 053 S-004 (C1/C2) — one conditional bean per built-in provider, mirroring the
 * conditions of main's hand-rolled {@code @Component} clients exactly
 * ({@code ai.openai.api-key}, {@code ai.claude.api-key}, {@code ai.gemini.api-key},
 * {@code ai.ollama.base-url}). No key, no bean, no connection.
 *
 * <p>Declared in main's bean-name order (claude, gemini, ollama, openai) so
 * {@code getAvailableProviders()} lists providers in the same order as main.
 *
 * <p>There is no Spring AI auto-configuration on this branch (non-starter modules only),
 * so these are the only chat models in the context.
 */
@Configuration(proxyBeanMethods = false)
@Slf4j
public class ChatModelRegistryConfig {

    @Bean
    @ConditionalOnProperty(name = "ai.claude.api-key")
    public ProviderChatModel claudeProviderChatModel(AiProperties ai) {
        AiProperties.ClaudeConfig c = ai.getClaude();
        log.info("Spring AI provider 'claude' baseUrl={} model={}", c.getBaseUrl(), c.getChatModel());
        return new ProviderChatModel(
                new ProviderInfo("claude", c.getBaseUrl(), c.getChatModel(), ProviderKind.ANTHROPIC),
                ProviderModelFactory.anthropic(c.getBaseUrl(), c.getApiKey(), c.getChatModel(), defaults(ai),
                        HttpTimeouts.restClientBuilder()));
    }

    @Bean
    @ConditionalOnProperty(name = "ai.gemini.api-key")
    public ProviderChatModel geminiProviderChatModel(AiProperties ai) {
        AiProperties.GeminiConfig c = ai.getGemini();
        log.info("Spring AI provider 'gemini' baseUrl={} model={}", c.getBaseUrl(), c.getChatModel());
        return new ProviderChatModel(
                new ProviderInfo("gemini", c.getBaseUrl(), c.getChatModel(), ProviderKind.GEMINI),
                ProviderModelFactory.gemini(c.getBaseUrl(), c.getApiKey(), c.getChatModel(), defaults(ai),
                        HttpTimeouts.readTimeoutMs()));
    }

    @Bean
    @ConditionalOnProperty(name = "ai.ollama.base-url")
    public ProviderChatModel ollamaProviderChatModel(AiProperties ai) {
        AiProperties.OllamaConfig c = ai.getOllama();
        log.info("Spring AI provider 'ollama' baseUrl={} model={}", c.getBaseUrl(), c.getChatModel());
        return new ProviderChatModel(
                new ProviderInfo("ollama", c.getBaseUrl(), c.getChatModel(), ProviderKind.OLLAMA),
                ProviderModelFactory.ollama(c.getBaseUrl(), c.getChatModel(), defaults(ai),
                        HttpTimeouts.restClientBuilder()));
    }

    @Bean
    @ConditionalOnProperty(name = "ai.openai.api-key")
    public ProviderChatModel openaiProviderChatModel(AiProperties ai) {
        AiProperties.OpenAiConfig c = ai.getOpenai();
        log.info("Spring AI provider 'openai' baseUrl={} model={}", c.getBaseUrl(), c.getChatModel());
        return new ProviderChatModel(
                new ProviderInfo("openai", c.getBaseUrl(), c.getChatModel(), ProviderKind.OPENAI_COMPATIBLE),
                ProviderModelFactory.openAi(c.getBaseUrl(), c.getApiKey(), c.getChatModel(), defaults(ai),
                        HttpTimeouts.restClientBuilder()));
    }

    static ProviderModelFactory.ChatDefaults defaults(AiProperties ai) {
        return new ProviderModelFactory.ChatDefaults(ai.getChat().getMaxTokens(), ai.getChat().getTemperature());
    }
}
