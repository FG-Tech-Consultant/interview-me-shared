package com.interviewme.aichat.springai.byok;

import com.interviewme.aichat.byok.ByokModelSpec;
import com.interviewme.aichat.springai.model.ProviderModelFactory;
import org.springframework.web.client.RestClient;

/**
 * Spec 053 S-010 (C3) — builds a Spring AI model for one user's BYOK configuration,
 * through the same {@link ProviderModelFactory} as the platform models:
 * <ul>
 *   <li>{@code openai} → {@code OpenAiChatModel} on {@code https://api.openai.com/v1};</li>
 *   <li>{@code custom-openai} → {@code OpenAiChatModel} on the user's base URL (required);</li>
 *   <li>{@code claude} → {@code AnthropicChatModel} on {@code https://api.anthropic.com/v1};</li>
 *   <li>{@code gemini} → {@code GoogleGenAiChatModel} (google-genai {@code Client}).</li>
 * </ul>
 * The decrypted key becomes a {@code String} only inside the builder call. These models are
 * never Spring beans; {@link ByokModelCache} keeps them by {@code configHash}.
 *
 * <p>Like main's BYOK clients, no HTTP timeouts are set (main's BYOK {@code RestClient}s had
 * none; changing that here would be a one-branch fix).
 */
public class ByokChatModelFactory {

    static final String OPENAI_DEFAULT_BASE = "https://api.openai.com/v1";
    static final String CLAUDE_DEFAULT_BASE = "https://api.anthropic.com/v1";
    static final String GEMINI_DEFAULT_BASE = "https://generativelanguage.googleapis.com/v1beta";

    /** BYOK calls carry max tokens / temperature per request; these are only builder defaults. */
    private static final ProviderModelFactory.ChatDefaults DEFAULTS = new ProviderModelFactory.ChatDefaults(null, null);

    /**
     * Throws exactly what {@link #create(ByokModelSpec)} would throw for {@code spec}
     * (unknown provider, missing custom base URL) without building a model. Lets the BYOK
     * router fail at the same point it did when it built the client itself (pre-053).
     */
    public static void preflight(ByokModelSpec spec) {
        String provider = spec.provider() == null ? "" : spec.provider();
        switch (provider) {
            case "openai", "claude", "gemini" -> { }
            case "custom-openai" -> {
                if (spec.baseUrl() == null || spec.baseUrl().isBlank()) {
                    throw new IllegalArgumentException("customBaseUrl is required for provider=custom-openai");
                }
            }
            default -> throw new IllegalArgumentException("Unknown BYOK provider: " + spec.provider());
        }
    }

    /**
     * @throws IllegalArgumentException for an unknown provider or a missing custom base URL
     */
    public ByokChatModel create(ByokModelSpec spec) {
        String model = spec.model();
        return switch (spec.provider() == null ? "" : spec.provider()) {
            case "openai" -> new ByokChatModel("openai", model,
                    ProviderModelFactory.openAi(OPENAI_DEFAULT_BASE, spec.apiKeyAsString(), model, DEFAULTS,
                            RestClient.builder()));
            case "custom-openai" -> {
                if (spec.baseUrl() == null || spec.baseUrl().isBlank()) {
                    throw new IllegalArgumentException("customBaseUrl is required for provider=custom-openai");
                }
                String label = spec.baseUrl().startsWith(OPENAI_DEFAULT_BASE) ? "openai" : "custom-openai";
                yield new ByokChatModel(label, model,
                        ProviderModelFactory.openAi(spec.baseUrl(), spec.apiKeyAsString(), model, DEFAULTS,
                                RestClient.builder()));
            }
            case "claude" -> new ByokChatModel("claude", model,
                    ProviderModelFactory.anthropic(CLAUDE_DEFAULT_BASE, spec.apiKeyAsString(), model, DEFAULTS,
                            RestClient.builder()));
            case "gemini" -> new ByokChatModel("gemini", model,
                    ProviderModelFactory.gemini(GEMINI_DEFAULT_BASE, spec.apiKeyAsString(), model, DEFAULTS, null));
            default -> throw new IllegalArgumentException("Unknown BYOK provider: " + spec.provider());
        };
    }
}
