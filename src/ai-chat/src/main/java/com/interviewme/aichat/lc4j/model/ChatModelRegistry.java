package com.interviewme.aichat.lc4j.model;

import dev.langchain4j.model.chat.ChatModel;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Spec 053 L-004 — named multi-provider registry (replaces main's {@code LlmClientRegistry}).
 * Neither framework has one, so it stays custom: a {@code Map<String, ChatModel>} plus the
 * {@link ProviderInfo} the router labels, the health indicator and the admin UI read.
 *
 * <p>Built-in providers win over {@code ai.extra-providers.*} on a name collision (a typo can't
 * shadow the real model); see {@link ChatModelRegistryConfig}.
 */
public final class ChatModelRegistry {

    /** Static metadata of one configured provider. {@code model} is its configured default model. */
    public record ProviderInfo(String name, String baseUrl, String model) {
    }

    /**
     * One configured provider: its metadata and its LangChain4j model. Published as a Spring
     * bean per built-in provider instead of the raw {@code ChatModel}, so provider models never
     * compete with other {@code ChatModel} beans for by-type injection.
     */
    public record Provider(ProviderInfo info, ChatModel model) {
        public Provider {
            Objects.requireNonNull(info, "info");
            Objects.requireNonNull(model, "model");
        }

        public String name() {
            return info.name();
        }
    }

    private final Map<String, Provider> providers;

    public ChatModelRegistry(List<Provider> providers) {
        Map<String, Provider> map = new LinkedHashMap<>();
        for (Provider p : providers) {
            map.putIfAbsent(p.name(), p);
        }
        this.providers = Collections.unmodifiableMap(map);
    }

    public ChatModel get(String provider) {
        Provider p = provider == null ? null : providers.get(provider);
        return p == null ? null : p.model();
    }

    public ProviderInfo info(String provider) {
        Provider p = provider == null ? null : providers.get(provider);
        return p == null ? null : p.info();
    }

    public boolean has(String provider) {
        return provider != null && providers.containsKey(provider);
    }

    public List<String> providerNames() {
        return List.copyOf(providers.keySet());
    }

    public Map<String, ChatModel> asMap() {
        Map<String, ChatModel> out = new LinkedHashMap<>();
        providers.forEach((name, p) -> out.put(name, p.model()));
        return Collections.unmodifiableMap(out);
    }
}
