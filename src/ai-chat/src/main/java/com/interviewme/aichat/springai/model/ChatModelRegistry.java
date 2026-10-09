package com.interviewme.aichat.springai.model;

import com.interviewme.aichat.config.AiProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spec 053 S-004 (C1) — the named multi-provider registry. Neither framework has one, so it
 * stays custom: a {@code Map<String, ChatModel>} plus {@link ProviderInfo} per name.
 *
 * <p>Merges the built-in provider beans from {@link ChatModelRegistryConfig} with one
 * {@code OpenAiChatModel} per {@code ai.extra-providers.<name>} entry. Same rules as main's
 * {@code LlmClientRegistry}: an extra provider with a blank base-url is skipped, and on a
 * name collision the built-in wins (a typo cannot shadow the real client).
 */
@Component
@Slf4j
public class ChatModelRegistry {

    private final Map<String, ProviderChatModel> providers;

    public ChatModelRegistry(List<ProviderChatModel> builtIns, AiProperties aiProperties) {
        Map<String, ProviderChatModel> merged = new LinkedHashMap<>();
        for (ProviderChatModel p : builtIns) {
            merged.putIfAbsent(p.name(), p);
        }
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
            ChatModel chatModel = ProviderModelFactory.openAi(cfg.getBaseUrl(), cfg.getApiKey(), model,
                    ChatModelRegistryConfig.defaults(aiProperties), HttpTimeouts.restClientBuilder());
            merged.put(name, new ProviderChatModel(
                    new ProviderInfo(name, cfg.getBaseUrl(), model, ProviderKind.OPENAI_COMPATIBLE), chatModel));
            log.info("Extra LLM provider '{}' registered baseUrl={} model={}", name, cfg.getBaseUrl(), model);
        });
        this.providers = Collections.unmodifiableMap(merged);
    }

    public ChatModel get(String provider) {
        ProviderChatModel p = provider == null ? null : providers.get(provider);
        return p != null ? p.chatModel() : null;
    }

    public ProviderInfo info(String provider) {
        ProviderChatModel p = provider == null ? null : providers.get(provider);
        return p != null ? p.info() : null;
    }

    public boolean has(String provider) {
        return provider != null && providers.containsKey(provider);
    }

    public List<String> providerNames() {
        return List.copyOf(providers.keySet());
    }

    public Map<String, ChatModel> asMap() {
        Map<String, ChatModel> out = new LinkedHashMap<>();
        providers.forEach((k, v) -> out.put(k, v.chatModel()));
        return Collections.unmodifiableMap(out);
    }
}
