package com.interviewme.config;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.springai.model.ChatModelRegistry;
import com.interviewme.aichat.springai.model.ProviderInfo;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * Actuator health for the default LLM provider: a HEAD to its base URL.
 *
 * <p>Spec 053 S-012 — provider presence, model and base URL come from the Spring AI
 * {@link ChatModelRegistry}'s {@link ProviderInfo} (the base URL exactly as configured).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LlmHealthIndicator implements HealthIndicator {

    private final AiProperties aiProperties;
    private final ChatModelRegistry registry;

    @Override
    public Health health() {
        String provider = aiProperties.getDefaultProvider();
        ProviderInfo client = registry.info(provider);

        if (client == null) {
            return Health.down()
                    .withDetail("provider", provider)
                    .withDetail("error", "No client configured for provider")
                    .build();
        }

        String baseUrl = client.baseUrl();
        if (baseUrl == null || baseUrl.isBlank()) {
            return Health.down()
                    .withDetail("provider", provider)
                    .withDetail("model", client.model())
                    .withDetail("error", "No base URL configured")
                    .build();
        }

        try {
            long start = System.currentTimeMillis();
            boolean reachable = checkConnectivity(baseUrl);
            long latency = System.currentTimeMillis() - start;

            if (reachable) {
                return Health.up()
                        .withDetail("provider", provider)
                        .withDetail("model", client.model())
                        .withDetail("baseUrl", baseUrl)
                        .withDetail("responseTimeMs", latency)
                        .build();
            } else {
                return Health.down()
                        .withDetail("provider", provider)
                        .withDetail("model", client.model())
                        .withDetail("baseUrl", baseUrl)
                        .withDetail("error", "Provider not reachable")
                        .build();
            }
        } catch (Exception e) {
            log.warn("LLM health check failed for provider={}: {}", provider, e.getMessage());
            return Health.down()
                    .withDetail("provider", provider)
                    .withDetail("model", client.model())
                    .withDetail("error", e.getMessage())
                    .build();
        }
    }

    private boolean checkConnectivity(String baseUrl) {
        try (HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build()) {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl))
                    .timeout(Duration.ofSeconds(5))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            // Any response (even 401/403) means the service is reachable
            return response.statusCode() < 500;
        } catch (Exception e) {
            return false;
        }
    }
}
