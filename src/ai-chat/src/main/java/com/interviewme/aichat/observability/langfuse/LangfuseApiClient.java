package com.interviewme.aichat.observability.langfuse;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The few Langfuse public-API calls that OTLP cannot carry: scores, and trace deletion
 * (forget-me + the retention purge that Langfuse OSS does not do on its own).
 *
 * <p>Traces themselves never go through here — they are OTLP spans.
 *
 * <p>Endpoints (Langfuse v4, https://api.reference.langfuse.com):
 * <ul>
 *   <li>{@code POST /api/public/ingestion} with a {@code score-create} event — the one
 *       legacy ingestion event type v4 still accepts in events-only mode.</li>
 *   <li>{@code GET /api/public/v2/observations?sessionId|userId|toStartTime} — to resolve
 *       trace ids. Cursor-paginated. <b>To Confirm</b> against a running v4 instance: the
 *       exact filter names and response envelope were taken from the docs, not exercised.</li>
 *   <li>{@code DELETE /api/public/traces} body {@code {"traceIds":[…]}} (≤ 1000 per call),
 *       asynchronous on the Langfuse side.</li>
 * </ul>
 *
 * <p>All methods swallow failures and log at WARN — callers are async/best-effort paths.
 */
@Slf4j
public class LangfuseApiClient {

    private static final int DELETE_BATCH = 1000;
    private static final int MAX_PAGES = 50;

    private final RestClient rest;

    public LangfuseApiClient(LangfuseProperties props) {
        SimpleClientHttpRequestFactory rf = new SimpleClientHttpRequestFactory();
        rf.setConnectTimeout((int) Math.min(Integer.MAX_VALUE, props.getExportTimeoutMs()));
        rf.setReadTimeout((int) Math.min(Integer.MAX_VALUE, props.getExportTimeoutMs()));
        this.rest = RestClient.builder()
            .requestFactory(rf)
            .baseUrl(stripTrailingSlash(props.getHost()))
            .defaultHeader(HttpHeaders.AUTHORIZATION, basicAuth(props.getPublicKey(), props.getSecretKey()))
            .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
            .build();
    }

    /** Numeric score on a trace (and optionally one observation inside it). */
    public void createScore(String traceId, String observationId, String name, double value,
                            String comment, String environment) {
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            String scoreId = UUID.randomUUID().toString();
            body.put("id", scoreId);
            body.put("traceId", traceId);
            if (observationId != null) body.put("observationId", observationId);
            body.put("name", name);
            body.put("value", value);
            body.put("dataType", "NUMERIC");
            if (comment != null) body.put("comment", comment);
            if (environment != null) body.put("environment", environment);

            Map<String, Object> event = new LinkedHashMap<>();
            event.put("id", UUID.randomUUID().toString());
            event.put("type", "score-create");
            event.put("timestamp", Instant.now().toString());
            event.put("body", body);

            rest.post().uri("/api/public/ingestion")
                .body(Map.of("batch", List.of(event)))
                .retrieve()
                .toBodilessEntity();
        } catch (Exception e) {
            log.warn("langfuse score failed name={} trace={}: {}", name, traceId, e.toString());
        }
    }

    public Set<String> traceIdsBySession(String sessionId) {
        return traceIds("sessionId", sessionId);
    }

    public Set<String> traceIdsByUser(String userId) {
        return traceIds("userId", userId);
    }

    public Set<String> traceIdsStartedBefore(Instant cutoff) {
        return traceIds("toStartTime", cutoff.toString());
    }

    /** Requests deletion; Langfuse applies it asynchronously. Returns how many ids were sent. */
    public int deleteTraces(Set<String> traceIds) {
        if (traceIds == null || traceIds.isEmpty()) {
            return 0;
        }
        List<String> all = new ArrayList<>(traceIds);
        int sent = 0;
        for (int from = 0; from < all.size(); from += DELETE_BATCH) {
            List<String> batch = all.subList(from, Math.min(all.size(), from + DELETE_BATCH));
            try {
                rest.method(org.springframework.http.HttpMethod.DELETE)
                    .uri("/api/public/traces")
                    .body(Map.of("traceIds", batch))
                    .retrieve()
                    .toBodilessEntity();
                sent += batch.size();
            } catch (Exception e) {
                log.warn("langfuse trace delete failed batch={}: {}", batch.size(), e.toString());
            }
        }
        return sent;
    }

    private Set<String> traceIds(String filter, String value) {
        Set<String> ids = new LinkedHashSet<>();
        if (value == null || value.isBlank()) {
            return ids;
        }
        String cursor = null;
        try {
            for (int page = 0; page < MAX_PAGES; page++) {
                final String c = cursor;
                JsonNode body = rest.get()
                    .uri(u -> {
                        u.path("/api/public/v2/observations")
                            .queryParam(filter, value)
                            .queryParam("fields", "core")
                            .queryParam("limit", 1000);
                        if (c != null) u.queryParam("cursor", c);
                        return u.build();
                    })
                    .retrieve()
                    .body(JsonNode.class);
                if (body == null) {
                    break;
                }
                for (JsonNode obs : body.path("data")) {
                    String traceId = obs.path("traceId").asText(null);
                    if (traceId != null && !traceId.isBlank()) ids.add(traceId);
                }
                String next = body.path("meta").path("cursor").asText(null);
                if (next == null || next.isBlank() || next.equals(cursor)) {
                    break;
                }
                cursor = next;
            }
        } catch (Exception e) {
            log.warn("langfuse trace lookup failed filter={}: {}", filter, e.toString());
        }
        return ids;
    }

    static String basicAuth(String publicKey, String secretKey) {
        String raw = (publicKey == null ? "" : publicKey) + ":" + (secretKey == null ? "" : secretKey);
        return "Basic " + Base64.getEncoder().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    static String stripTrailingSlash(String url) {
        if (url == null) return "";
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
