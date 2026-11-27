package com.interviewme.aichat.guard.jev;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Spec 057 Lane D — {@code interviewme.guard.jev.*}. Ships OFF and unconfigured: with
 * {@code enabled=false} or a blank key/URL the client makes no HTTP call and every verdict is
 * {@code unavailable}. The key comes from the environment only ({@code INTERVIEWME_JEV_API_KEY});
 * it is never logged and never part of {@link #toString()}.
 *
 * @param enabled        master switch ({@code INTERVIEWME_JEV_ENABLED})
 * @param baseUrl        Jev host; the client POSTs to {@code {baseUrl}/v1/systemone}
 * @param apiKey         TypeSafe API key, sent as {@code Authorization: Bearer}
 * @param model          model id sent in the request; null/blank = {@code jev-1.14.0} (pinned: an alias moves
 *                       with each release and the thresholds were tuned on this version — Spec 059)
 * @param timeoutMs      connect and read timeout; null = 1500
 * @param blockThreshold override of the policy's block threshold (Spec 059: {@code jev-guard-battery.json}
 *                       {@code policy.blockThreshold}, 0.7); null/blank = use the file
 */
@ConfigurationProperties(prefix = "interviewme.guard.jev")
public record JevGuardProperties(
        boolean enabled, String baseUrl, String apiKey, String model, Integer timeoutMs, Double blockThreshold) {

    static final int DEFAULT_TIMEOUT_MS = 1500;
    static final String DEFAULT_MODEL = "jev-1.14.0";

    public JevGuardProperties {
        baseUrl = baseUrl == null ? "" : baseUrl.trim();
        apiKey = apiKey == null ? "" : apiKey.trim();
        model = model == null || model.isBlank() ? DEFAULT_MODEL : model.trim();
        timeoutMs = timeoutMs == null || timeoutMs < 1 ? DEFAULT_TIMEOUT_MS : timeoutMs;
        blockThreshold = blockThreshold == null || blockThreshold.isNaN() ? null : blockThreshold;
    }

    /** Switched on AND both the URL and the key are set. */
    public boolean configured() {
        return enabled && !baseUrl.isEmpty() && !apiKey.isEmpty();
    }

    /** Why the client is inert, or null when it is configured. Never contains the key. */
    String inertReason() {
        if (!enabled) return "disabled";
        if (apiKey.isEmpty()) return "noApiKey";
        if (baseUrl.isEmpty()) return "noBaseUrl";
        return null;
    }

    @Override
    public String toString() {
        return "JevGuardProperties[enabled=" + enabled + ", baseUrl=" + baseUrl
                + ", apiKey=" + (apiKey.isEmpty() ? "<empty>" : "<set>") + ", model=" + model
                + ", timeoutMs=" + timeoutMs + ", blockThreshold=" + blockThreshold + "]";
    }
}
