package com.interviewme.aichat.resilience;

/**
 * Spec 038 — failure-mode contract values for {@link LlmResilience}.
 *
 * <p>Decision rule (from ADR-008):
 * <ul>
 *   <li>{@link #GRACEFUL_FALLBACK} — public visitor surfaces, recruiter
 *       wizards that "must complete", and applicant chats. UX rule: the
 *       user must keep going even when the LLM is degraded. The response
 *       carries a {@code source} field whose value identifies the
 *       degraded mode (e.g. {@code FALLBACK}, {@code DEGRADED_CHAT}).
 *       Reaching {@code GlobalExceptionHandler} with an
 *       {@code LlmUnavailableException} is a bug — the WARN-on-leak in the
 *       handler exists to surface it.</li>
 *   <li>{@link #BUBBLE_503} — optional drafts (LinkedIn post draft, exports,
 *       LinkedIn import analysis) where the user can simply retry. Frontend
 *       reads {@code Retry-After} header (default 30s, overridable per
 *       endpoint via {@link LlmResilience#retryAfterSeconds()}) and renders
 *       a countdown button. Coins refund on the bubbling exception path.</li>
 * </ul>
 */
public enum LlmResilienceMode {
    GRACEFUL_FALLBACK,
    BUBBLE_503
}
