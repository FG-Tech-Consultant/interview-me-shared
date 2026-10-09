package com.interviewme.config;

import com.interviewme.aichat.config.AiProperties;
import com.interviewme.aichat.lc4j.model.ChatModelRegistry;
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
 * Reachability of the default LLM provider's base URL.
 *
 * <p>Spec 053 L-012 — reads provider name, base URL and model from the LangChain4j
 * {@link ChatModelRegistry} metadata ({@code ProviderInfo}), the same values main resolved from
 * {@code AiProperties} per provider (extra providers included).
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
        ChatModelRegistry.ProviderInfo client = registry.info(provider);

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
