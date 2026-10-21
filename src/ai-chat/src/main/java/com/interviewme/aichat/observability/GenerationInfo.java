package com.interviewme.aichat.observability;

/**
 * What the router knows about one provider attempt. {@code tenantId}/{@code userId} are raw
 * and only used (pseudonymised) when the generation has no enclosing trace and therefore
 * becomes the root of its own trace — e.g. JOB_POSTING_AI or SALARY_SUGGESTION calls.
 *
 * @param attempt 1-based attempt number inside a routed (failover) call
 */
public record GenerationInfo(
    String requestKind,
    String provider,
    String model,
    String source,
    Long tenantId,
    Long userId,
    int attempt,
    Integer maxTokens,
    Double temperature
) {}
