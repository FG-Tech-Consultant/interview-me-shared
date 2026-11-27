package com.interviewme.aichat.resilience;

/**
 * Spec 048 — coarse classification of a provider call failure. Drives failover
 * eligibility and alerting urgency; never shown to end users.
 */
public enum LlmErrorCategory {
    /** HTTP 429 — rate limit or upstream quota exhausted. Alert immediately. */
    RATE_LIMIT_QUOTA,
    /** HTTP 401/403 — bad or expired credentials (e.g. CLI session logged out). Alert immediately. */
    AUTH,
    /** HTTP 5xx from the provider. */
    SERVER,
    /** Connect/read timeout or other I/O failure reaching the provider. */
    TIMEOUT,
    /** Other 4xx — request-shaped problem (bad model name, payload too large…). */
    CLIENT,
    /** Spec 053 — 2xx whose body is an error (proxy relayed a failed CLI run as content). */
    ERROR_IN_BODY,
    /** Anything else (parse errors, unexpected runtime failures). */
    UNKNOWN
}
