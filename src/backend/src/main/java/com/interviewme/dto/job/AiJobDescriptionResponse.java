package com.interviewme.dto.job;

import java.util.List;

/**
 * Wave 31 — response shape for {@code POST /api/v1/jobs/ai/generate-description}.
 *
 * <p>Spec 038 / ADR-008 — added {@link Source} discriminator + {@link #fallback(String)}
 * factory so the wizard can render a degraded "AI temporarily unavailable —
 * write the description manually" affordance instead of error-banner-and-bail
 * when the LLM is down. {@code source=LLM} is the success path; {@code FALLBACK}
 * means all data fields are null and the recruiter must type the description.
 */
public record AiJobDescriptionResponse(
    String description,
    String requirements,
    String benefits,
    List<String> suggestedSkills,
    List<String> suggestedNiceToHave,
    Source source,
    String reason
) {
    public enum Source { LLM, FALLBACK }

    /** Backwards-compat factory used by tests + non-fallback success path. */
    public AiJobDescriptionResponse(
        String description,
        String requirements,
        String benefits,
        List<String> suggestedSkills,
        List<String> suggestedNiceToHave
    ) {
        this(description, requirements, benefits, suggestedSkills, suggestedNiceToHave,
            Source.LLM, null);
    }

    /**
     * Spec 038 — degraded response when the LLM throws
     * {@link com.interviewme.aichat.exception.LlmUnavailableException}. Wizard
     * renders the description step with a yellow info banner + manual-entry
     * textarea, mirroring the salary step's existing fallback UX.
     */
    public static AiJobDescriptionResponse fallback(String reason) {
        return new AiJobDescriptionResponse(null, null, null, null, null,
            Source.FALLBACK, reason);
    }
}
