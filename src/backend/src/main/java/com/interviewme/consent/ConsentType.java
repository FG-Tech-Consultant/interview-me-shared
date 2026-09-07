package com.interviewme.consent;

/**
 * Spec 039 — kind of consent/audit event stored in {@code consent_record}.
 */
public enum ConsentType {
    /** Explicit checkbox acceptance at account registration (email/password or Google OAuth). */
    REGISTRATION,
    /** Implied consent recorded once per anonymous chat session (public profile chat, job-fit chat). */
    ANON_CHAT,
    /** Anonymized proof that a forget-me deletion request was honored. */
    FORGET_ME,
    /** Spec 041 — a partner system provisioned this account on the professional's behalf; the professional confirms on claim. */
    PARTNER_PROVISION
}
