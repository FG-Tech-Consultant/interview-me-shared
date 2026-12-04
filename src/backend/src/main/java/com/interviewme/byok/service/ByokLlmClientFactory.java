package com.interviewme.byok.service;

import com.interviewme.aichat.client.LlmChatMessage;
import com.interviewme.aichat.client.LlmClient;
import com.interviewme.aichat.client.LlmRequest;
import com.interviewme.aichat.client.LlmResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Builds transient {@link LlmClient} adapters from a per-call
 * (provider, model, customBaseUrl, apiKey) tuple supplied by BYOK. These
 * clients are NOT registered as Spring beans — they are constructed for
 * exactly one call, then discarded. The plaintext key lives in the
 * client instance for the duration of the call only.
 *
 * <p>Reuses the request-shape logic from the singleton platform clients
 * (OpenAi/Claude/Gemini) but with per-call credentials, so existing
 * provider integrations don't drift between platform-paid and BYOK-paid
 * paths.
 */
@Component
@Slf4j
public class ByokLlmClientFactory {

    private static final String OPENAI_DEFAULT_BASE = "https://api.openai.com/v1";
    private static final String CLAUDE_DEFAULT_BASE = "https://api.anthropic.com/v1";
    private static final String GEMINI_DEFAULT_BASE = "https://generativelanguage.googleapis.com/v1beta";

    // Redirects are never followed: an allow-listed host must not bounce the
    // request (and the user's bearer key) to an internal address.
    private static final ClientHttpRequestFactory NO_REDIRECT_REQUEST_FACTORY = noRedirectRequestFactory();

    private final ByokBaseUrlPolicy baseUrlPolicy;

    public ByokLlmClientFactory(ByokBaseUrlPolicy baseUrlPolicy) {
        this.baseUrlPolicy = baseUrlPolicy;
    }

    private static ClientHttpRequestFactory noRedirectRequestFactory() {
        HttpClient httpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(10))
            .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofSeconds(120));
        return factory;
    }

    public LlmClient build(String provider, String model, String customBaseUrl, String apiKey) {
        if (provider == null) {
            throw new IllegalArgumentException("BYOK provider is required");
        }
        return switch (provider) {
            case "openai" -> new ByokOpenAiClient(OPENAI_DEFAULT_BASE, model, apiKey);
            case "claude" -> new ByokClaudeClient(CLAUDE_DEFAULT_BASE, model, apiKey);
            case "gemini" -> new ByokGeminiClient(GEMINI_DEFAULT_BASE, model, apiKey);
            case "custom-openai" -> new ByokOpenAiClient(baseUrlPolicy.validate(customBaseUrl), model, apiKey);
            default -> throw new IllegalArgumentException("Unknown BYOK provider: " + provider);
        };
    }

    /** OpenAI-compatible (also handles custom OpenAI-compatible endpoints). */
    static final class ByokOpenAiClient implements LlmClient {
        private final String model;
        private final RestClient restClient;
        private final String providerName;

        ByokOpenAiClient(String baseUrl, String model, String apiKey) {
            this.model = model;
            this.providerName = baseUrl.startsWith(OPENAI_DEFAULT_BASE) ? "openai" : "custom-openai";
            this.restClient = RestClient.builder()
                .requestFactory(NO_REDIRECT_REQUEST_FACTORY)
                .baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
        }

        @Override
        public LlmResponse complete(LlmRequest request) {
            String effectiveModel = request.modelOverride() != null ? request.modelOverride() : model;
            List<Map<String, String>> messages = new ArrayList<>();
            messages.add(Map.of("role", "system", "content", request.systemPrompt()));
            for (LlmChatMessage msg : request.messages()) {
                messages.add(Map.of("role", msg.role(), "content", msg.content()));
            }
            Map<String, Object> body = Map.of(
                "model", effectiveModel,
                "messages", messages,
                "max_tokens", request.maxTokens(),
                "temperature", request.temperature()
            );
            long start = System.currentTimeMillis();
            @SuppressWarnings("unchecked")
            Map<String, Object> response = restClient.post()
                .uri("/chat/completions")
                .body(body)
                .retrieve()
                .body(Map.class);
            long latency = System.currentTimeMillis() - start;

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> choices = (List<Map<String, Object>>) response.get("choices");
            @SuppressWarnings("unchecked")
            Map<String, Object> message = (Map<String, Object>) choices.get(0).get("message");
            String content = (String) message.get("content");

            int promptTokens = 0;
            int completionTokens = 0;
            int totalTokens = 0;
            @SuppressWarnings("unchecked")
            Map<String, Object> usage = (Map<String, Object>) response.get("usage");
            if (usage != null) {
                if (usage.get("prompt_tokens") instanceof Number n) promptTokens = n.intValue();
                if (usage.get("completion_tokens") instanceof Number n) completionTokens = n.intValue();
                if (usage.get("total_tokens") instanceof Number n) totalTokens = n.intValue();
                if (totalTokens == 0) totalTokens = promptTokens + completionTokens;
                if (promptTokens == 0 && completionTokens == 0 && totalTokens > 0) {
                    completionTokens = totalTokens;
                }
            }
            return new LlmResponse(content, promptTokens, completionTokens, totalTokens, providerName, effectiveModel, latency);
        }

        @Override
        public String getModel() {
            return model;
        }

        @Override
        public String getProvider() {
            return providerName;
        }
    }

    static final class ByokClaudeClient implements LlmClient {
        private final String model;
        private final RestClient restClient;

        ByokClaudeClient(String baseUrl, String model, String apiKey) {
            this.model = model;
            this.restClient = RestClient.builder()
                .requestFactory(NO_REDIRECT_REQUEST_FACTORY)
                .baseUrl(baseUrl)
                .defaultHeader("x-api-key", apiKey)
                .defaultHeader("anthropic-version", "2023-06-01")
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
        }

        @Override
        public LlmResponse complete(LlmRequest request) {
            String effectiveModel = request.modelOverride() != null ? request.modelOverride() : model;
            List<Map<String, String>> messages = new ArrayList<>();
            for (LlmChatMessage msg : request.messages()) {
                messages.add(Map.of("role", msg.role(), "content", msg.content()));
            }
            Map<String, Object> body = Map.of(
                "model", effectiveModel,
                "system", request.systemPrompt(),
                "messages", messages,
                "max_tokens", request.maxTokens(),
                "temperature", request.temperature()
            );
            long start = System.currentTimeMillis();
            @SuppressWarnings("unchecked")
            Map<String, Object> response = restClient.post()
                .uri("/messages")
                .body(body)
                .retrieve()
                .body(Map.class);
            long latency = System.currentTimeMillis() - start;

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> contentBlocks = (List<Map<String, Object>>) response.get("content");
            String text = (String) contentBlocks.get(0).get("text");

            int inputTokens = 0;
            int outputTokens = 0;
            @SuppressWarnings("unchecked")
            Map<String, Object> usage = (Map<String, Object>) response.get("usage");
            if (usage != null) {
                if (usage.get("input_tokens") instanceof Number i) inputTokens += i.intValue();
                if (usage.get("output_tokens") instanceof Number o) outputTokens += o.intValue();
                // Anthropic prompt-cache attribution: see ClaudeLlmClient javadoc.
                if (usage.get("cache_creation_input_tokens") instanceof Number n) inputTokens += n.intValue();
                if (usage.get("cache_read_input_tokens") instanceof Number n) inputTokens += n.intValue();
            }
            return new LlmResponse(text, inputTokens, outputTokens, "claude", effectiveModel, latency);
        }

        @Override
        public String getModel() {
            return model;
        }

        @Override
        public String getProvider() {
            return "claude";
        }
    }

    static final class ByokGeminiClient implements LlmClient {
        private final String baseUrl;
        private final String model;
        private final String apiKey;
        private final RestClient restClient;

        ByokGeminiClient(String baseUrl, String model, String apiKey) {
            this.baseUrl = baseUrl;
            this.model = model;
            this.apiKey = apiKey;
            this.restClient = RestClient.builder()
                .requestFactory(NO_REDIRECT_REQUEST_FACTORY)
                .baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
        }

        @Override
        public LlmResponse complete(LlmRequest request) {
            String effectiveModel = request.modelOverride() != null ? request.modelOverride() : model;
            List<Map<String, Object>> contents = new ArrayList<>();
            for (LlmChatMessage msg : request.messages()) {
                String role = "user".equals(msg.role()) ? "user" : "model";
                contents.add(Map.of(
                    "role", role,
                    "parts", List.of(Map.of("text", msg.content()))
                ));
            }
            Map<String, Object> body = Map.of(
                "contents", contents,
                "systemInstruction", Map.of(
                    "parts", List.of(Map.of("text", request.systemPrompt()))
                ),
                "generationConfig", Map.of(
                    "maxOutputTokens", request.maxTokens(),
                    "temperature", request.temperature()
                )
            );
            long start = System.currentTimeMillis();
            @SuppressWarnings("unchecked")
            Map<String, Object> response = restClient.post()
                .uri("/models/{model}:generateContent?key={key}", effectiveModel, apiKey)
                .body(body)
                .retrieve()
                .body(Map.class);
            long latency = System.currentTimeMillis() - start;

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> candidates = (List<Map<String, Object>>) response.get("candidates");
            @SuppressWarnings("unchecked")
            Map<String, Object> content = (Map<String, Object>) candidates.get(0).get("content");
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> parts = (List<Map<String, Object>>) content.get("parts");
            String text = (String) parts.get(0).get("text");

            int promptTokens = 0;
            int candidatesTokens = 0;
            int totalTokens = 0;
            @SuppressWarnings("unchecked")
            Map<String, Object> usage = (Map<String, Object>) response.get("usageMetadata");
            if (usage != null) {
                if (usage.get("promptTokenCount") instanceof Number n) promptTokens = n.intValue();
                if (usage.get("candidatesTokenCount") instanceof Number n) candidatesTokens = n.intValue();
                if (usage.get("totalTokenCount") instanceof Number n) totalTokens = n.intValue();
                if (totalTokens == 0) totalTokens = promptTokens + candidatesTokens;
                if (promptTokens == 0 && candidatesTokens == 0 && totalTokens > 0) {
                    candidatesTokens = totalTokens;
                }
            }
            return new LlmResponse(text, promptTokens, candidatesTokens, totalTokens, "gemini", effectiveModel, latency);
        }

        @Override
        public String getModel() {
            return model;
        }

        @Override
        public String getProvider() {
            return "gemini";
        }
    }
}
