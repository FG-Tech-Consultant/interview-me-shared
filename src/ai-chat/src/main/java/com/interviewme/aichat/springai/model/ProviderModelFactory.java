package com.interviewme.aichat.springai.model;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.anthropic.AnthropicChatOptions;
import org.springframework.ai.anthropic.api.AnthropicApi;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatOptions;
import org.springframework.ai.model.ApiKey;
import org.springframework.ai.model.NoopApiKey;
import org.springframework.ai.model.SimpleApiKey;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.http.HttpMethod;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestClient;

/**
 * Spec 053 S-004 — builds the Spring AI chat models for one provider. Shared by the
 * platform registry ({@link ChatModelRegistryConfig}, {@link ChatModelRegistry}) and the
 * BYOK factory, so the two paths cannot drift.
 *
 * <p>URL convention: every {@code baseUrl} is taken exactly as configured on main, where
 * the hand-rolled clients appended {@code /chat/completions} (OpenAI), {@code /messages}
 * (Anthropic) and {@code /api/chat} (Ollama). Spring AI's OpenAI and Anthropic APIs default
 * to {@code /v1/...} paths, so the paths are overridden here. Without that, the
 * claude-proxy base {@code http://host:3457/v1} would become {@code /v1/v1/chat/completions}.
 *
 * <p>Every model gets {@link NoRetry#TEMPLATE}: failover belongs to {@code RoutingChatModel}.
 *
 * <p>Every RestClient-based model also gets a {@link MainWireBodyInterceptor}, which puts the
 * serialised request back into main's exact body ({@code "stream": false} dropped for OpenAI and
 * Anthropic, single text blocks as plain strings for Anthropic, no empty {@code tools} for
 * Ollama). The Gemini model talks through the google-genai SDK and keeps the SDK's encoding.
 */
public final class ProviderModelFactory {

    /** Main appended these to the configured base URL; kept identical on this branch. */
    public static final String OPENAI_COMPLETIONS_PATH = "/chat/completions";
    public static final String OPENAI_EMBEDDINGS_PATH = "/embeddings";
    public static final String ANTHROPIC_MESSAGES_PATH = "/messages";

    /**
     * Defers every HTTP error to {@code RestClient}'s built-in default status handler, the one
     * main's hand-written clients got from {@code retrieve()}: a 4xx/5xx becomes
     * {@code HttpClientErrorException} / {@code HttpServerErrorException} (status subclass,
     * message {@code "401 Unauthorized: <body>"}) instead of Spring AI's
     * {@code NonTransientAiException("401 - <body>")}. Callers that read the exception (BYOK
     * error codes, failover classification, failure events) therefore see exactly what they
     * saw on main; e.g. a 403 still maps to {@code INVALID_API_KEY} through "Forbidden".
     * ({@code hasError} is false, so this handler never handles anything itself; the client
     * falls through to its default handler.)
     */
    static final ResponseErrorHandler MAIN_ERROR_HANDLER = new ResponseErrorHandler() {
        @Override
        public boolean hasError(ClientHttpResponse response) {
            return false;
        }

        @Override
        public void handleError(java.net.URI url, HttpMethod method, ClientHttpResponse response) {
            // never called: hasError is always false
        }
    };

    /** Main's Ollama client always sent {@code num_ctx: 16384}. */
    static final int OLLAMA_NUM_CTX = 16_384;

    /** Request-level defaults (main sent {@code ai.chat.max-tokens} / {@code ai.chat.temperature} on every call). */
    public record ChatDefaults(Integer maxTokens, Double temperature) {
    }

    private ProviderModelFactory() {
    }

    public static OpenAiApi openAiApi(String baseUrl, String apiKey, RestClient.Builder restClientBuilder) {
        return OpenAiApi.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey(apiKey))
                .completionsPath(OPENAI_COMPLETIONS_PATH)
                .embeddingsPath(OPENAI_EMBEDDINGS_PATH)
                .restClientBuilder(restClientBuilder)
                .responseErrorHandler(MAIN_ERROR_HANDLER)
                .build();
    }

    public static OpenAiChatModel openAi(String baseUrl, String apiKey, String model, ChatDefaults defaults,
                                         RestClient.Builder restClientBuilder) {
        return OpenAiChatModel.builder()
                .openAiApi(openAiApi(baseUrl, apiKey,
                        restClientBuilder.requestInterceptor(new MainWireBodyInterceptor(ProviderKind.OPENAI_COMPATIBLE))))
                .defaultOptions(OpenAiChatOptions.builder()
                        .model(model)
                        .maxTokens(defaults.maxTokens())
                        .temperature(defaults.temperature())
                        .build())
                .retryTemplate(NoRetry.TEMPLATE)
                .build();
    }

    public static AnthropicChatModel anthropic(String baseUrl, String apiKey, String model, ChatDefaults defaults,
                                               RestClient.Builder restClientBuilder) {
        AnthropicApi api = AnthropicApi.builder()
                .baseUrl(baseUrl)
                .completionsPath(ANTHROPIC_MESSAGES_PATH)
                .apiKey(apiKey(apiKey))
                .restClientBuilder(restClientBuilder.requestInterceptor(new MainWireBodyInterceptor(ProviderKind.ANTHROPIC)))
                .responseErrorHandler(MAIN_ERROR_HANDLER)
                .build();
        return AnthropicChatModel.builder()
                .anthropicApi(api)
                .defaultOptions(AnthropicChatOptions.builder()
                        .model(model)
                        .maxTokens(defaults.maxTokens())
                        .temperature(defaults.temperature())
                        .build())
                .retryTemplate(NoRetry.TEMPLATE)
                .build();
    }

    /**
     * Gemini through the Google GenAI SDK. Main's base URL carries the API version
     * ({@code https://generativelanguage.googleapis.com/v1beta}); the SDK takes the host
     * and the version separately, so the last path segment is split off when it looks like
     * a version.
     *
     * @param readTimeoutMs request timeout in ms, or null for the SDK default
     */
    public static GoogleGenAiChatModel gemini(String baseUrl, String apiKey, String model, ChatDefaults defaults,
                                              Long readTimeoutMs) {
        HttpOptions.Builder http = HttpOptions.builder();
        String[] split = splitApiVersion(baseUrl);
        if (split[0] != null) http.baseUrl(split[0]);
        if (split[1] != null) http.apiVersion(split[1]);
        if (readTimeoutMs != null) http.timeout((int) Math.min(Integer.MAX_VALUE, readTimeoutMs));
        Client client = Client.builder().apiKey(apiKey).vertexAI(false).httpOptions(http.build()).build();
        return GoogleGenAiChatModel.builder()
                .genAiClient(client)
                .defaultOptions(GoogleGenAiChatOptions.builder()
                        .model(model)
                        .maxOutputTokens(defaults.maxTokens())
                        .temperature(defaults.temperature())
                        .build())
                .retryTemplate(NoRetry.TEMPLATE)
                .build();
    }

    public static OllamaChatModel ollama(String baseUrl, String model, ChatDefaults defaults,
                                         RestClient.Builder restClientBuilder) {
        OllamaApi api = OllamaApi.builder().baseUrl(baseUrl)
                .restClientBuilder(restClientBuilder.requestInterceptor(new MainWireBodyInterceptor(ProviderKind.OLLAMA)))
                .responseErrorHandler(MAIN_ERROR_HANDLER)
                .build();
        return OllamaChatModel.builder()
                .ollamaApi(api)
                .defaultOptions(OllamaChatOptions.builder()
                        .model(model)
                        .numPredict(defaults.maxTokens())
                        .temperature(defaults.temperature())
                        .numCtx(OLLAMA_NUM_CTX)
                        .build())
                .retryTemplate(NoRetry.TEMPLATE)
                .build();
    }

    /** {@code [host-with-trailing-slash, version]}; either may be null. */
    static String[] splitApiVersion(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            return new String[] {null, null};
        }
        String trimmed = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        int slash = trimmed.lastIndexOf('/');
        if (slash > "https://".length()) {
            String last = trimmed.substring(slash + 1);
            if (last.matches("v\\d+[A-Za-z0-9]*")) {
                return new String[] {trimmed.substring(0, slash + 1), last};
            }
        }
        return new String[] {trimmed + "/", null};
    }

    /** Blank keys (local CLI proxies) send no Authorization header instead of failing the builder. */
    private static ApiKey apiKey(String key) {
        return key == null || key.isBlank() ? new NoopApiKey() : new SimpleApiKey(key);
    }
}
