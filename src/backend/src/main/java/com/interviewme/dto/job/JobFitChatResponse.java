package com.interviewme.dto.job;

import java.util.List;
import java.util.UUID;

/**
 * Spec 038 / ADR-008 — added {@link Source} discriminator + {@link #degraded(String)}
 * factory so the chat widgets can render a degraded "AI temporarily degraded"
 * inline assistant turn instead of a 5xx banner when the LLM is down.
 * {@code source=LLM} (default) is the success path; {@code DEGRADED_CHAT} means
 * the {@code message} is a static degraded copy and {@code fitScore} is null.
 */
public record JobFitChatResponse(
    String message,
    UUID sessionToken,
    FitScore fitScore,
    Source source
) {
    public enum Source { LLM, DEGRADED_CHAT, NO_PROFILE }

    public record FitScore(
        int overallScore,
        List<String> matchedSkills,
        List<String> gapSkills,
        String recommendation
    ) {}

    /** Backwards-compat factory used by existing call sites — defaults source to LLM. */
    public JobFitChatResponse(String message, UUID sessionToken, FitScore fitScore) {
        this(message, sessionToken, fitScore, Source.LLM);
    }

    /**
     * Spec 038 — degraded response when the LLM throws
     * {@link com.interviewme.aichat.exception.LlmUnavailableException}. The
     * frontend renders this as a normal assistant bubble with a small
     * "(AI temporarily degraded)" caption — never a red error banner.
     */
    public static JobFitChatResponse degraded(UUID sessionToken, String message) {
        return new JobFitChatResponse(message, sessionToken, null, Source.DEGRADED_CHAT);
    }

    /**
     * Bug-fix-fit-logged-in (2026-05-09) — graceful response when an
     * authenticated candidate triggers fit-from-profile but has no profile
     * yet. Previously the controller returned 422 with an empty body; the
     * FE rendered a generic error banner instead of guiding the user to
     * build a profile. Now the FE branches on this source and shows the
     * "complete your profile" copy + a CTA to /profile.
     */
    public static JobFitChatResponse noProfile(String message) {
        return new JobFitChatResponse(message, null, null, Source.NO_PROFILE);
    }
}
