package com.interviewme.aichat.lc4j.model;

import dev.langchain4j.http.client.HttpClientBuilder;
import dev.langchain4j.model.anthropic.AnthropicChatModel;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import dev.langchain4j.model.googleai.GoogleAiGeminiChatModel;
import dev.langchain4j.model.ollama.OllamaChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;

import java.util.List;

/**
 * Spec 053 L-004 — the one place that builds LangChain4j provider chat models, shared by the
 * platform registry ({@link ChatModelRegistryConfig}) and BYOK
 * ({@code lc4j.byok.ByokChatModelFactory}).
 *
 * <p>Every model gets the same hardening:
 * <ul>
 *   <li>{@link Lc4jHttpTimeouts} transport (connect 5 s / read 120 s by default); every model
 *       also gets {@link RequestShapeHttpClient} (main's exact request bodies);</li>
 *   <li>{@code maxRetries(0)} — main never retried; failover is the router's job, and a retry
 *       inside the model would multiply claude-proxy subprocesses under load;</li>
 *   <li>{@code logRequests(false)} / {@code logResponses(false)} — prompts carry visitor text and
 *       BYOK headers carry user keys;</li>
 *   <li>the given listeners (the usage listener on platform and BYOK models, none on the BYOK
 *       connection probe).</li>
 * </ul>
 * Per-call {@code max_tokens} / {@code temperature} / model come from the {@code ChatRequest}.
 */
public final class ProviderModelFactory {

    /** Placeholder bearer token for keyless OpenAI-compatible endpoints (the claude-proxy). */
    public static final String NO_KEY = "not-needed";

    private ProviderModelFactory() {
    }

    /** OpenAI or any OpenAI-compatible endpoint (claude-proxy, extra providers, BYOK custom-openai). */
    public static ChatModel openAi(String baseUrl, String apiKey, String model, List<ChatModelListener> listeners) {
        return openAi(baseUrl, apiKey, model, listeners, Lc4jHttpTimeouts.httpClientBuilder());
    }

    /** As {@link #openAi(String, String, String, List)} over the given transport (BYOK: no timeouts). */
    public static ChatModel openAi(String baseUrl, String apiKey, String model, List<ChatModelListener> listeners,
                                   HttpClientBuilder transport) {
        return OpenAiChatModel.builder()
                .httpClientBuilder(RequestShapeHttpClient.wrap(transport, RequestShapeHttpClient.Flavor.OPENAI))
                .baseUrl(baseUrl)
                .apiKey(apiKey == null || apiKey.isBlank() ? NO_KEY : apiKey)
                .modelName(model)
                .maxRetries(0)
                .logRequests(false)
                .logResponses(false)
                .listeners(listeners)
                .build();
    }

    public static ChatModel anthropic(String baseUrl, String apiKey, String model, List<ChatModelListener> listeners) {
        return anthropic(baseUrl, apiKey, model, listeners, Lc4jHttpTimeouts.httpClientBuilder());
    }

    public static ChatModel anthropic(String baseUrl, String apiKey, String model, List<ChatModelListener> listeners,
                                      HttpClientBuilder transport) {
        AnthropicChatModel.AnthropicChatModelBuilder builder = AnthropicChatModel.builder()
                .httpClientBuilder(RequestShapeHttpClient.wrap(transport, RequestShapeHttpClient.Flavor.ANTHROPIC))
                .apiKey(keyOrPlaceholder(apiKey))
                .modelName(model)
                .maxRetries(0)
                .logRequests(false)
                .logResponses(false)
                .listeners(listeners);
        if (baseUrl != null && !baseUrl.isBlank()) {
            builder.baseUrl(baseUrl);
        }
        return builder.build();
    }

    public static ChatModel gemini(String baseUrl, String apiKey, String model, List<ChatModelListener> listeners) {
        return gemini(baseUrl, apiKey, model, listeners, Lc4jHttpTimeouts.httpClientBuilder());
    }

    public static ChatModel gemini(String baseUrl, String apiKey, String model, List<ChatModelListener> listeners,
                                   HttpClientBuilder transport) {
        GoogleAiGeminiChatModel.GoogleAiGeminiChatModelBuilder builder = GoogleAiGeminiChatModel.builder()
                .httpClientBuilder(RequestShapeHttpClient.wrap(transport, RequestShapeHttpClient.Flavor.GEMINI))
                .apiKey(keyOrPlaceholder(apiKey))
                .modelName(model)
                .maxRetries(0)
                .logRequests(false)
                .logResponses(false)
                .listeners(listeners);
        if (baseUrl != null && !baseUrl.isBlank()) {
            builder.baseUrl(baseUrl);
        }
        return builder.build();
    }

    /**
     * main's clients were created whenever {@code ai.<provider>.api-key} was <em>present</em>, even
     * empty ({@code CLAUDE_API_KEY=} in the compose files), so the provider is registered and
     * listed; a call then fails with the provider's auth error. LangChain4j's Anthropic / Gemini
     * builders reject a blank key at construction, which would abort startup — so a blank key
     * becomes a placeholder that the provider rejects the same way.
     */
    static String keyOrPlaceholder(String apiKey) {
        return apiKey == null || apiKey.isBlank() ? NO_KEY : apiKey;
    }

    /** Ollama keeps main's {@code num_ctx=16384}. */
    public static ChatModel ollama(String baseUrl, String model, List<ChatModelListener> listeners) {
        return OllamaChatModel.builder()
                .httpClientBuilder(RequestShapeHttpClient.wrap(Lc4jHttpTimeouts.httpClientBuilder(),
                        RequestShapeHttpClient.Flavor.OLLAMA))
                .baseUrl(baseUrl)
                .modelName(model)
                .numCtx(16384)
                .maxRetries(0)
                .logRequests(false)
                .logResponses(false)
                .listeners(listeners)
                .build();
    }
}
