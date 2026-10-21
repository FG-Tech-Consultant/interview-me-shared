package com.interviewme.aichat.observability.langfuse;

import com.interviewme.aichat.observability.ContentMasker;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * {@code langfuse.*} — bound from {@code LANGFUSE_*} env vars in application.yml.
 * Disabled by default: with {@code enabled=false} no exporter, no HTTP client and no
 * OTel SDK object is created, and every call site gets the no-op implementation.
 */
@Data
@ConfigurationProperties(prefix = "langfuse")
public class LangfuseProperties {

    private boolean enabled = false;

    /** Base URL, e.g. {@code http://127.0.0.1:3100} (self-hosted) or {@code https://cloud.langfuse.com}. */
    private String host = "http://127.0.0.1:3100";

    private String publicKey;
    private String secretKey;

    /** {@code langfuse.environment} attribute — keeps DEV and PROD apart in one project. */
    private String environment = "dev";

    /** {@code langfuse.release} attribute — the app version. */
    private String release;

    /** NONE | MASKED | FULL. See {@link ContentMasker}. */
    private ContentMasker.Mode captureContent = ContentMasker.Mode.MASKED;

    /** Per-field cap for exported input/output (the CONTEXT block alone is ~15 k chars). */
    private int maxContentChars = 32_000;

    /** HMAC key for {@code Pseudonymizer}. Required (>= 32 chars) when enabled. */
    private String pseudonymKey;

    /** Head sampling of new traces, 0.0–1.0. Scores and erasure handle unsampled traces. */
    private double sampleRate = 1.0;

    /** OTLP export timeout. The export runs on the BatchSpanProcessor thread, never on the request. */
    private long exportTimeoutMs = 10_000;

    /** Batch flush interval. */
    private long scheduleDelayMs = 2_000;

    /**
     * Langfuse OSS has no automatic retention (it is an EE / Cloud-Pro feature), so the
     * 90-day window main enforces on {@code rag_audit} is re-implemented as a nightly API
     * purge. 0 disables it.
     */
    private int retentionDays = 90;
}
