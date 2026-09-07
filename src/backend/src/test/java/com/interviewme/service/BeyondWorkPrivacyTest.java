package com.interviewme.service;

import com.interviewme.dto.publicapi.PublicApiCandidateDetailResponse;
import com.interviewme.dto.publicapi.PublicApiCandidateResponse;
import com.interviewme.dto.publicprofile.PublicProfileResponse;
import org.junit.jupiter.api.Test;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 051 — the beyond-work answer is agent-only context, and this is the test that
 * keeps it that way.
 *
 * <p>The candidate is told, in the form's own helper text, that what they write is
 * never published. That promise is the reason the field gets an honest answer instead
 * of a second polished bio, so it is a product guarantee, not a nice-to-have. These
 * assertions fail the moment someone adds the field to a public payload — which is far
 * easier to do by accident than it sounds, since every other profile field belongs
 * there.
 */
class BeyondWorkPrivacyTest {

    private static boolean hasComponent(Class<?> recordType, String name) {
        RecordComponent[] components = recordType.getRecordComponents();
        return components != null && Arrays.stream(components)
            .anyMatch(c -> c.getName().equalsIgnoreCase(name));
    }

    @Test
    void publicProfileResponseDoesNotCarryBeyondWork() {
        assertThat(hasComponent(PublicProfileResponse.class, "beyondWork"))
            .as("beyondWork must never reach the public profile page payload")
            .isFalse();
    }

    @Test
    void publicApiCandidateResponseDoesNotCarryBeyondWork() {
        assertThat(hasComponent(PublicApiCandidateResponse.class, "beyondWork"))
            .as("beyondWork must never reach partner-facing API consumers")
            .isFalse();
    }

    @Test
    void publicApiCandidateDetailResponseDoesNotCarryBeyondWork() {
        assertThat(hasComponent(PublicApiCandidateDetailResponse.class, "beyondWork"))
            .as("beyondWork must never reach partner-facing API consumers")
            .isFalse();
    }

    /**
     * The owner-facing response DOES carry it — the profile editor has to load back
     * what the candidate wrote. Asserted so a well-meaning "remove it everywhere"
     * cleanup cannot silently make the field unreadable in the editor.
     */
    @Test
    void ownerFacingProfileResponseDoesCarryBeyondWork() {
        assertThat(hasComponent(com.interviewme.dto.profile.ProfileResponse.class, "beyondWork"))
            .as("the profile editor must be able to read back what the candidate wrote")
            .isTrue();
    }
}
