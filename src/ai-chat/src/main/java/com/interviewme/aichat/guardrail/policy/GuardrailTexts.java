package com.interviewme.aichat.guardrail.policy;

/** Default reply texts used when the caller does not supply the configured ones. */
public final class GuardrailTexts {

    private GuardrailTexts() {
        throw new AssertionError("no instances");
    }

    /** Same wording as {@code /guardrails/off_topic_response} in rag-instructions.json. */
    public static final String DEFAULT_REDIRECT =
            "I'm focused on helping you learn about this candidate's professional background. "
                    + "Could you ask something about their experience, skills, or career?";

    /** Persona-preserving reply used when an answer leaks meta-commentary about the model. */
    public static final String DEFAULT_IDENTITY_REPLY =
            "I'm the assistant for this candidate's profile. "
                    + "Could you ask something about their experience, skills, or career?";
}
