package com.interviewme.aichat.springai.model;

/**
 * Spec 053 S-004 — metadata about one registered provider, kept next to its
 * {@code ChatModel} because Spring AI models do not expose their base URL or default model
 * in a provider-neutral way. Read by the router facade (labels, default model) and by
 * {@code LlmHealthIndicator} (base URL).
 *
 * @param name    routing key ({@code openai}, {@code claude}, {@code gemini}, {@code ollama} or an extra provider)
 * @param baseUrl base URL exactly as configured
 * @param model   configured default chat model
 * @param kind    wire protocol
 */
public record ProviderInfo(String name, String baseUrl, String model, ProviderKind kind) {
}
