package com.interviewme.service.chat;

import com.interviewme.model.Profile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Spec 053 C-003 — the candidate fields the profile-chat system prompt renders. A plain
 * value so the prompt assembler (and its golden contract test) needs no JPA entity.
 */
public record ProfilePromptFacts(
        String fullName,
        String headline,
        String summary,
        String location,
        List<String> languages
) {
    public ProfilePromptFacts {
        languages = languages == null ? List.of() : Collections.unmodifiableList(new ArrayList<>(languages));
    }

    public static ProfilePromptFacts from(Profile profile) {
        return new ProfilePromptFacts(profile.getFullName(), profile.getHeadline(),
                profile.getSummary(), profile.getLocation(), profile.getLanguages());
    }
}
