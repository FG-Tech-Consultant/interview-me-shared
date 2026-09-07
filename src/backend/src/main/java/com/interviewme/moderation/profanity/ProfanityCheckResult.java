package com.interviewme.moderation.profanity;

import java.util.Collections;
import java.util.List;

public record ProfanityCheckResult(boolean clean, List<String> detectedTerms) {

    public static ProfanityCheckResult ok() {
        return new ProfanityCheckResult(true, Collections.emptyList());
    }

    public static ProfanityCheckResult dirty(List<String> terms) {
        return new ProfanityCheckResult(false, List.copyOf(terms));
    }
}
