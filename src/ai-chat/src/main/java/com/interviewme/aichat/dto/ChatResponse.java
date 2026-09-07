package com.interviewme.aichat.dto;

import java.util.UUID;

/**
 * Spec 038 / ADR-008 — added {@link Source} discriminator + {@link #degraded(UUID, Long, String)}
 * factory so the public profile chat can render a degraded inline assistant
 * turn instead of bubbling a 5xx when the LLM is down. {@code source=LLM}
 * (default) is the success path; {@code DEGRADED_CHAT} means the
 * {@code message} is a static degraded copy and {@code messageId} is the id
 * of the saved FAILED-row placeholder.
 *
 * <p>Spec 042 — {@code ragDebug} is non-null only when the caller explicitly
 * requested a retrieval strategy (test mode); it carries content-free
 * retrieval telemetry for live strategy comparison.
 *
 * <p>Spec 043 — {@code ragTrace} is non-null only when {@code ChatRequest.debug}
 * is set (test-mode console); it carries the full, size-bounded RAG pipeline
 * trace. The default public path never receives it.
 */
public record ChatResponse(
    String message,
    UUID sessionToken,
    Long messageId,
    QuotaInfo quotaInfo,
    Source source,
    RagDebugInfo ragDebug,
    RagTraceDto ragTrace
) {
    public enum Source { LLM, DEGRADED_CHAT }

    /** Backwards-compat factory used by existing call sites — defaults source to LLM. */
    public ChatResponse(String message, UUID sessionToken, Long messageId, QuotaInfo quotaInfo) {
        this(message, sessionToken, messageId, quotaInfo, Source.LLM, null, null);
    }

    /** Backwards-compat constructor for pre-042 call sites — no debug info. */
    public ChatResponse(String message, UUID sessionToken, Long messageId, QuotaInfo quotaInfo, Source source) {
        this(message, sessionToken, messageId, quotaInfo, source, null, null);
    }

    /** Spec 042 compat constructor — ragDebug without the 043 trace. */
    public ChatResponse(String message, UUID sessionToken, Long messageId, QuotaInfo quotaInfo,
                        Source source, RagDebugInfo ragDebug) {
        this(message, sessionToken, messageId, quotaInfo, source, ragDebug, null);
    }

    /**
     * Spec 038 — degraded response on LLM failure. {@code quotaInfo} is null
     * because the failed call should not have charged the user (coins are
     * refunded by the service before this DTO is returned).
     */
    public static ChatResponse degraded(UUID sessionToken, Long messageId, String message) {
        return new ChatResponse(message, sessionToken, messageId, null, Source.DEGRADED_CHAT);
    }
}
