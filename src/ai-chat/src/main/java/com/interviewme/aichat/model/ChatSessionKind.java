package com.interviewme.aichat.model;

/**
 * Discriminator for {@link ChatSession}'s typed-anchor split (migration
 * 20260507050103). Pairs with the (profileId, jobId) columns per the
 * ck_chat_session_kind_columns CHECK constraint.
 *
 * <ul>
 *   <li>{@link #PROFILE} — public profile chat (ChatService); profileId set, jobId null.</li>
 *   <li>{@link #JOB} — job-fit / application chat (JobFitChatService,
 *       ApplicationChatService); jobId set, profileId null.</li>
 *   <li>{@link #VISITOR_PROFILE} — reserved: visitor-flow on a profile,
 *       distinct from default profile chat. Currently unused at the
 *       ChatSession layer (visitor-flow uses {@code visitor_session},
 *       a different table) but reserved here so the discriminator is
 *       complete and the CHECK constraint allows for future use without
 *       another migration.</li>
 * </ul>
 *
 * <p>Persisted as VARCHAR(20) on {@link ChatSession#getSessionKind()} rather than
 * a JPA enum to allow rolling deploys: a service writing {@code "PROFILE"} can
 * coexist with one writing {@code ChatSessionKind.PROFILE.name()}.</p>
 */
public enum ChatSessionKind {
    PROFILE,
    JOB,
    VISITOR_PROFILE
}
