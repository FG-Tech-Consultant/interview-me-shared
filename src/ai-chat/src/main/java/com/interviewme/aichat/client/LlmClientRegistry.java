package com.interviewme.aichat.client;

import com.interviewme.aichat.config.AiProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 048 — single source of truth for available LLM providers. Merges the
 * Spring-discovered {@code LlmClient} beans (openai / claude / gemini / ollama,
 * each conditional on its config) with extra OpenAI-compatible providers built
 * from {@code ai.extra-providers.<name>}. Extra providers with a blank base-url
 * are skipped; a name collision with a Spring bean keeps the bean and logs a
 * warning (built-ins win so a typo can't shadow the real client).
 */
@Component
@Slf4j
public class LlmClientRegistry {

    private final Map<String, LlmClient> clients;

    public LlmClientRegistry(Map<String, LlmClient> springClients, AiProperties aiProperties) {
        Map<String, LlmClient> merged = new LinkedHashMap<>(springClients);
        aiProperties.getExtraProviders().forEach((name, cfg) -> {
            if (cfg.getBaseUrl() == null || cfg.getBaseUrl().isBlank()) {
                log.info("Extra LLM provider '{}' skipped (no base-url configured)", name);
                return;
            }
            if (merged.containsKey(name)) {
                log.warn("Extra LLM provider '{}' collides with a built-in client — keeping the built-in", name);
                return;
            }
            String model = cfg.getChatModel() != null ? cfg.getChatModel() : "default";
            merged.put(name, new OpenAiCompatibleLlmClient(name, cfg.getBaseUrl(), cfg.getApiKey(), model));
            log.info("Extra LLM provider '{}' registered baseUrl={} model={}", name, cfg.getBaseUrl(), model);
        });
        this.clients = java.util.Collections.unmodifiableMap(merged);
    }

    public LlmClient get(String provider) {
        return clients.get(provider);
    }

    public boolean has(String provider) {
        return provider != null && clients.containsKey(provider);
    }

    public List<String> providerNames() {
        return List.copyOf(clients.keySet());
    }

    public Map<String, LlmClient> asMap() {
        return clients;
    }
}
