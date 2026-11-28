package com.interviewme.service;

/**
 * Spec 061 — the assistants converse only in Portuguese, English or Spanish.
 *
 * <p>The public profile chat reads its wording from {@code rag-instructions.json
 * /guardrails/language_policy}; this class holds the fallback copy of the refusal (pinned to the
 * JSON by {@code ChatLanguagePolicyTest}) and the one-line rule for the job-side chats
 * ({@link JobFitChatService}, {@link ApplicationChatService}), whose prompts are built in code.
 *
 * <p>The refusal is always English on purpose: one deterministic sentence (recognisable by
 * {@code RefusalMarkers} and the Jev output guard), English being the platform default, and it
 * names the three languages in their own spelling so the visitor can switch.
 */
public final class ChatLanguagePolicy {

    /** Placeholder used in the JSON rules; replaced by {@link #UNSUPPORTED_LANGUAGE_RESPONSE}. */
    public static final String PLACEHOLDER = "{{unsupported_language_response}}";

    public static final String UNSUPPORTED_LANGUAGE_RESPONSE = "Sorry, I can only chat in English, "
            + "Portuguese (português) or Spanish (español). Please ask your question in one of these languages.";

    /** Rule appended LAST to the job-fit / application chat prompts (the proxy reads the end best). */
    public static final String JOB_CHAT_RULE = "LANGUAGE POLICY: you converse only in Portuguese, English or "
            + "Spanish. When the candidate writes in one of these, reply in that language. If the candidate's latest "
            + "message is written in any other language, do not answer it: reply ONLY with this exact sentence, "
            + "without any tags: \"" + UNSUPPORTED_LANGUAGE_RESPONSE + "\" Names, companies, technologies, job "
            + "titles or a few foreign words inside a Portuguese, English or Spanish sentence do not change its "
            + "language.";

    private ChatLanguagePolicy() {}

    /** Replaces {@link #PLACEHOLDER} with the refusal sentence. */
    public static String fill(String text, String refusal) {
        return text == null ? null : text.replace(PLACEHOLDER, refusal);
    }
}
