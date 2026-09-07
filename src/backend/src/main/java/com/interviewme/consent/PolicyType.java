package com.interviewme.consent;

/**
 * Spec 040 — kind of versioned legal document tracked in {@code policy_document}.
 *
 * <p>Terms and Privacy are versioned independently (each is its own row per
 * version) so a bump to one does not force re-acceptance of the other, even
 * though today they ship together.
 */
public enum PolicyType {
    TERMS,
    PRIVACY
}
