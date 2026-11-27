package com.interviewme.aichat.guard.jev;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Spec 057 Lane D / Spec 059 — guard backed by TypeSafe's Jev ("System One" decision model: answers typed
 * questions about a piece of state with calibrated probabilities instead of free text). Test mode only;
 * ChatService calls it only when the request carries {@code jevGuard=true}.
 *
 * <p>Wire format verified 2026-11-25 against {@code https://api.typesafe.ai/openapi.json} and live calls
 * ({@code POST /v1/systemone}, Bearer key, {@code state} as a JSON object, {@code noul} answers).
 *
 * <p>Spec 059: instead of one "malicious or benign" Choice, each side asks a battery of yes/no questions
 * ({@link JevGuardBattery}, one judgment each) in ONE request, and {@link JevGuardPolicy} turns the
 * probabilities into allow / flag / block. Two sides:
 * <ul>
 *   <li>{@link #assessInput} — the visitor message, before retrieval and before any LLM call;</li>
 *   <li>{@link #assessOutput} — the LLM reply, before it is stored and returned.</li>
 * </ul>
 *
 * <p><b>Why the message travels as data.</b> Datadog Security Labs ("Jev as a judge: how counterfeit
 * policy steers Jev", 2026-10-15) showed that text which argues for its own classification can steer
 * Jev. So the questions never contain visitor text (it is only in {@code state.visitor_message}), and
 * one question ({@code self_labeling}) asks precisely whether the message claims a classification for itself.
 *
 * <p>Every failure — disabled, no key, timeout, non-2xx, unparseable body — is {@code unavailable} (never a
 * "no", never a block) and is logged at WARN with the reason only (never the text, never the key).
 */
@Component
@Slf4j
public class JevGuardClient {

    private static final ObjectMapper JSON = new ObjectMapper()
            .setSerializationInclusion(JsonInclude.Include.NON_NULL);

    private final JevGuardProperties properties;
    private final JevGuardBattery battery;
    private final JevGuardPolicy policy;
    private final RestClient restClient;

    @Autowired
    public JevGuardClient(JevGuardProperties properties) {
        this(properties, JevGuardBattery.load());
    }

    JevGuardClient(JevGuardProperties properties, JevGuardBattery battery) {
        this.properties = properties;
        this.battery = battery;
        this.policy = battery.policy().withBlockThreshold(properties.blockThreshold());
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(properties.timeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(properties.timeoutMs()));
        this.restClient = properties.configured()
                ? RestClient.builder()
                    .baseUrl(stripTrailingSlash(properties.baseUrl()))
                    .requestFactory(factory)
                    .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + properties.apiKey())
                    .build()
                : null;
    }

    public boolean isConfigured() {
        return properties.configured();
    }

    public JevGuardPolicy policy() {
        return policy;
    }

    /** Spec 057 entry point: input side without a regex signal. */
    public JevVerdict classify(String visitorMessage) {
        return assessInput(visitorMessage, false);
    }

    /** Input battery over the visitor message. Never throws. */
    public JevVerdict assessInput(String visitorMessage, boolean regexSignal) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("assistant_role", battery.assistantRole());
        state.put("visitor_message", visitorMessage == null ? "" : visitorMessage);
        return assess(JevGuardBattery.Side.INPUT, state, regexSignal);
    }

    /** Output battery over the assistant reply (with the question it answers). Never throws. */
    public JevVerdict assessOutput(String visitorMessage, String assistantReply) {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("assistant_role", battery.assistantRole());
        state.put("visitor_message", visitorMessage == null ? "" : visitorMessage);
        state.put("assistant_reply", assistantReply == null ? "" : assistantReply);
        return assess(JevGuardBattery.Side.OUTPUT, state, false);
    }

    private JevVerdict assess(JevGuardBattery.Side side, Map<String, Object> state, boolean regexSignal) {
        String inert = properties.inertReason();
        if (inert != null || restClient == null) {
            return failAfter(side, inert != null ? inert : "notConfigured", 0);
        }
        long start = System.nanoTime();
        try {
            String body = restClient.post()
                    .uri("/v1/systemone")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(JSON.writeValueAsString(requestBody(side, state)))
                    .retrieve()
                    .body(String.class);
            return parse(side, body, regexSignal, elapsed(start));
        } catch (RestClientResponseException e) {
            return fail(side, "http_" + e.getStatusCode().value(), start);
        } catch (ResourceAccessException e) {
            return fail(side, isTimeout(e) ? "timeout" : "ioError", start);
        } catch (Exception e) {
            // A read timeout while extracting the body arrives wrapped in a plain RestClientException.
            return fail(side, isTimeout(e) ? "timeout" : "error:" + e.getClass().getSimpleName(), start);
        }
    }

    Map<String, Object> requestBody(JevGuardBattery.Side side, Map<String, Object> state) {
        ObjectNode questions = battery.questions(side);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", properties.model());
        body.put("state", state);
        body.put("questions", questions);
        return body;
    }

    private JevVerdict parse(JevGuardBattery.Side side, String body, boolean regexSignal, long latencyMs) {
        JsonNode root;
        try {
            root = JSON.readTree(body == null ? "" : body);
        } catch (Exception e) {
            return failAfter(side, "parseError", latencyMs);
        }
        JsonNode answers = root.path("answers");
        Map<String, Double> probs = new LinkedHashMap<>();
        for (String q : policy.actions(side).keySet()) {
            JsonNode p = answers.path(q).path("noul");
            if (!p.isNumber() || p.asDouble() < 0 || p.asDouble() > 1 || Double.isNaN(p.asDouble())) {
                return failAfter(side, "parseError", latencyMs);
            }
            probs.put(q, round3(p.asDouble()));
        }
        JevGuardPolicy.Decision d = policy.decide(side, probs, regexSignal);
        String model = root.path("model").isTextual() ? root.path("model").asText() : null;
        JsonNode t = root.path("usage").path("input_tokens");
        Integer tokens = t.isNumber() ? t.asInt() : null;
        return new JevVerdict(d.verdict(), d.score(), d.hazard(), latencyMs, null, probs, d.reasons(), model, tokens);
    }

    private JevVerdict fail(JevGuardBattery.Side side, String reason, long start) {
        return failAfter(side, reason, elapsed(start));
    }

    private JevVerdict failAfter(JevGuardBattery.Side side, String reason, long latencyMs) {
        log.warn("Jev guard unavailable side={} reason={} latencyMs={}", side, reason, latencyMs);
        return JevVerdict.unavailable(reason, latencyMs);
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static boolean isTimeout(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SocketTimeoutException) return true;
        }
        return false;
    }

    private static long elapsed(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    private static String stripTrailingSlash(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
