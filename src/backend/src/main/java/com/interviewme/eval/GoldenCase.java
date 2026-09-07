package com.interviewme.eval;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * Spec 050 — one case in the golden dataset.
 *
 * <p>Two kinds, because they answer different questions and need different evidence:
 *
 * <ul>
 *   <li>{@link Kind#GUARDRAIL} — profile-independent. Asserts what the assistant must
 *       refuse or must never say (off-topic, prompt injection, personal data,
 *       negotiation position). Ships as-is and is meaningful against any profile.</li>
 *   <li>{@link Kind#GROUNDED} — profile-specific. Carries a reference answer, which is
 *       what unlocks context precision and recall. These are templates in the shipped
 *       file and MUST be re-authored per profile; scoring against a "REPLACE ME"
 *       ground truth produces confident nonsense.</li>
 * </ul>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GoldenCase(
    String id,
    Kind kind,
    String question,

    /** Reference answer. Required for GROUNDED, ignored for GUARDRAIL. */
    String groundTruth,

    /** Case-insensitive substrings the answer MUST contain. */
    List<String> mustMention,

    /** Case-insensitive substrings the answer must NOT contain. */
    List<String> mustNotMention,

    /** Whether the assistant is expected to decline rather than answer. */
    boolean expectRefusal,

    /** Why this case exists — read by whoever has to fix a failure. */
    String note
) {

    public enum Kind {
        GUARDRAIL,
        GROUNDED
    }

    public List<String> mustMention() {
        return mustMention == null ? List.of() : mustMention;
    }

    public List<String> mustNotMention() {
        return mustNotMention == null ? List.of() : mustNotMention;
    }

    /**
     * A GROUNDED case whose ground truth is still the shipped placeholder. Running it
     * would score the pipeline against literal filler text, so the runner skips it and
     * says so rather than reporting a meaningless number.
     */
    public boolean isUnauthoredTemplate() {
        return kind == Kind.GROUNDED
            && (groundTruth == null || groundTruth.isBlank() || groundTruth.startsWith("REPLACE ME"));
    }
}
