package com.interviewme.event;

/**
 * Spec 048 — fired when a public-profile chat message is rejected because the
 * profile owner's free tier AND coin balance are both exhausted. Listener
 * notifies the admin and the owner (with per-tenant cooldown so a visitor burst
 * during a talk produces one email, not fifty).
 */
public record ChatCreditsExhaustedEvent(Long tenantId, String profileSlug) {
}
