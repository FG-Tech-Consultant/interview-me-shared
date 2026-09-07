package com.interviewme.moderation.profanity;

import java.util.List;

/**
 * Thrown by validation paths when public-facing name-like input contains
 * terms flagged by the platform-wide profanity gate. Carries the offending
 * field name plus the matched dictionary terms so the GlobalExceptionHandler
 * can build a structured 400 ProblemDetails (see Wave 27 spec AC-3).
 */
public class ProfanityDetectedException extends RuntimeException {

    private final String field;
    private final List<String> detectedTerms;

    public ProfanityDetectedException(String field, List<String> detectedTerms) {
        super("Profanity detected in field '" + field + "'");
        this.field = field;
        this.detectedTerms = List.copyOf(detectedTerms);
    }

    public String getField() {
        return field;
    }

    public List<String> getDetectedTerms() {
        return detectedTerms;
    }
}
