package com.interviewme.aichat.client;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Spec 048 — parameterized OpenAI-compatible client for providers registered via
 * {@code ai.extra-providers.<name>} (codex CLI proxy, any direct API bridge).
 * Not a Spring bean: instances are built by {@link LlmClientRegistry} at startup,
 * one per configured extra provider.
 */
public class OpenAiCompatibleLlmClient implements LlmClient {

    private final String provider;
    private final String model;
    private final RestClient restClient;

    public OpenAiCompatibleLlmClient(String provider, String baseUrl, String apiKey, String model) {
        this.provider = provider;
        this.model = model;
        this.restClient = RestClient.builder()
                .requestFactory(LlmHttpTimeouts.requestFactory())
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

        @SuppressWarnings("unchecked")
        Map<String, Object> usage = (Map<String, Object>) response.get("usage");
        OpenAiUsage.Tokens tokens = OpenAiUsage.from(usage, messages);

        return new LlmResponse(content, tokens.promptTokens(), tokens.completionTokens(),
                tokens.totalTokens(), provider, effectiveModel, latency);
    }

    @Override
    public String getModel() {
        return model;
    }

    @Override
    public String getProvider() {
        return provider;
    }
}
