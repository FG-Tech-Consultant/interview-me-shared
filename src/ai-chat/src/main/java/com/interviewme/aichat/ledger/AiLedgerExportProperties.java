package com.interviewme.aichat.ledger;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code interviewme.features.ai-ledger-export.*}. The flag ships OFF; the URL and the key come from the
 * environment only and are empty by default. A blank URL or key with the flag on means "not configured": the job
 * reads nothing and makes no HTTP call.
 *
 * @param enabled        master switch ({@code INTERVIEWME_AI_LEDGER_ENABLED}); also gates every bean of this package
 * @param baseUrl        ledger base URL, for example {@code http://host.docker.internal:18101/ai-ledger/}
 * @param apiKey         APP key issued by the ledger; never logged, never in {@link #toString()}
 * @param batchSize      rows per request, 1 to 500; null or absent = 200
 * @param timeoutSeconds connect and response timeout; null or absent = 10
 */
@ConfigurationProperties(prefix = "interviewme.features.ai-ledger-export")
public record AiLedgerExportProperties(
        boolean enabled, String baseUrl, String apiKey, Integer batchSize, Integer timeoutSeconds) {

    public static final String FLAG = "interviewme.features.ai-ledger-export.enabled";
    public static final String PREFIX = "interviewme.features.ai-ledger-export";
    static final int DEFAULT_BATCH_SIZE = 200;
    static final int MAX_BATCH_SIZE = 500;
    static final int DEFAULT_TIMEOUT_SECONDS = 10;

    public AiLedgerExportProperties {
        baseUrl = baseUrl == null ? "" : baseUrl.trim();
        apiKey = apiKey == null ? "" : apiKey.trim();
        batchSize = batchSize == null ? DEFAULT_BATCH_SIZE : batchSize;
        timeoutSeconds = timeoutSeconds == null ? DEFAULT_TIMEOUT_SECONDS : timeoutSeconds;
        if (batchSize < 1 || batchSize > MAX_BATCH_SIZE) {
            throw new IllegalArgumentException(PREFIX + ".batch-size must be between 1 and " + MAX_BATCH_SIZE
                    + ", got " + batchSize);
        }
        if (timeoutSeconds < 1) {
            throw new IllegalArgumentException(PREFIX + ".timeout-seconds must be at least 1, got " + timeoutSeconds);
        }
    }

    /** Both the URL and the key are set. */
    public boolean configured() {
        return !baseUrl.isEmpty() && !apiKey.isEmpty();
    }

    @Override
    public String toString() {
        return "AiLedgerExportProperties[enabled=" + enabled + ", baseUrl=" + baseUrl + ", apiKey=***, batchSize="
                + batchSize + ", timeoutSeconds=" + timeoutSeconds + "]";
    }
}
