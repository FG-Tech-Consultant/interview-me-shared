package com.interviewme.dto.job;

import java.util.List;
import java.util.UUID;

/**
 * Spec 038 / ADR-008 — added {@link Source} discriminator + {@link #degraded(UUID, String)}
 * factory so the application chat can render a degraded assistant turn
 * instead of a 5xx when the LLM is down. {@code DEGRADED_CHAT} means the
 * {@code message} is a static degraded copy, {@code phase} is "degraded",
 * application is not advanced.
 */
public record ApplicationChatResponse(
    String message,
    UUID sessionToken,
    String phase,
    boolean applicationComplete,
    ApplicationSummary summary,
    Source source
) {
    public enum Source { LLM, DEGRADED_CHAT }

    public record ApplicationSummary(
        String candidateName,
        String candidateEmail,
        Integer fitScore,
        List<String> matchedSkills,
        List<String> gapSkills,
        String recommendation
    ) {}

    /** Backwards-compat factory — defaults source to LLM. */
    public ApplicationChatResponse(
        String message,
        UUID sessionToken,
        String phase,
        boolean applicationComplete,
        ApplicationSummary summary
    ) {
        this(message, sessionToken, phase, applicationComplete, summary, Source.LLM);
    }

    /**
     * Spec 038 — degraded response on LLM failure.
     */
    public static ApplicationChatResponse degraded(UUID sessionToken, String message) {
        return new ApplicationChatResponse(message, sessionToken, "degraded", false, null,
            Source.DEGRADED_CHAT);
    }
}
