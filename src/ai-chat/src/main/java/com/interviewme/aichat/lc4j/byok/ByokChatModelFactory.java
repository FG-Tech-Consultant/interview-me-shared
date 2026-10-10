package com.interviewme.aichat.lc4j.byok;

import com.interviewme.aichat.byok.ByokModelSpec;
import com.interviewme.aichat.lc4j.model.Lc4jHttpTimeouts;
import com.interviewme.aichat.lc4j.model.ProviderModelFactory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;

import java.util.List;

/**
 * Spec 053 L-010 (C3) — builds a LangChain4j {@link ChatModel} for a user's BYOK configuration
 * (replaces main's 270-line {@code ByokLlmClientFactory} of hand-written RestClient calls).
 *
 * <p>Providers: {@code openai} (api.openai.com), {@code claude} (Anthropic), {@code gemini}
 * (Google AI), {@code custom-openai} (any OpenAI-compatible base URL, required). The decrypted key
 * is turned into a {@code String} only inside the builder call ({@link ByokModelSpec#apiKeyAsString()}
 * as the argument) and is never logged: every model has request/response logging off. As on main,
 * BYOK calls have no HTTP timeouts ({@link Lc4jHttpTimeouts#unboundedHttpClientBuilder()}).
 */
public final class ByokChatModelFactory {

    static final String OPENAI_DEFAULT_BASE = "https://api.openai.com/v1";
    static final String CLAUDE_DEFAULT_BASE = "https://api.anthropic.com/v1";
    static final String GEMINI_DEFAULT_BASE = "https://generativelanguage.googleapis.com/v1beta";

    private ByokChatModelFactory() {
    }

    /**
     * @throws IllegalArgumentException unknown provider, or {@code custom-openai} without a base URL
     */
    public static ChatModel create(ByokModelSpec spec, List<ChatModelListener> listeners) {
        return switch (spec.provider()) {
            case "openai" -> ProviderModelFactory.openAi(OPENAI_DEFAULT_BASE, spec.apiKeyAsString(), spec.model(), listeners,
                    Lc4jHttpTimeouts.unboundedHttpClientBuilder());
            case "claude" -> ProviderModelFactory.anthropic(CLAUDE_DEFAULT_BASE, spec.apiKeyAsString(), spec.model(), listeners,
                    Lc4jHttpTimeouts.unboundedHttpClientBuilder());
            case "gemini" -> ProviderModelFactory.gemini(GEMINI_DEFAULT_BASE, spec.apiKeyAsString(), spec.model(), listeners,
                    Lc4jHttpTimeouts.unboundedHttpClientBuilder());
            case "custom-openai" -> ProviderModelFactory.openAi(requireBaseUrl(spec), spec.apiKeyAsString(), spec.model(), listeners,
                    Lc4jHttpTimeouts.unboundedHttpClientBuilder());
            default -> throw new IllegalArgumentException("Unknown BYOK provider: " + spec.provider());
        };
    }

    /**
     * Provider label recorded on usage rows and alert events — main's BYOK client
     * {@code getProvider()}: an OpenAI-compatible endpoint is {@code openai} only on api.openai.com.
     */
    public static String providerLabel(ByokModelSpec spec) {
        return switch (spec.provider()) {
            case "openai" -> "openai";
            case "custom-openai" -> spec.baseUrl() != null && spec.baseUrl().startsWith(OPENAI_DEFAULT_BASE)
                    ? "openai" : "custom-openai";
            default -> spec.provider();
        };
    }

    private static String requireBaseUrl(ByokModelSpec spec) {
        if (spec.baseUrl() == null || spec.baseUrl().isBlank()) {
            throw new IllegalArgumentException("customBaseUrl is required for provider=custom-openai");
        }
        return spec.baseUrl();
    }
}
