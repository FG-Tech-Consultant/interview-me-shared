package com.interviewme.dto.job;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.OffsetDateTime;

/**
 * Wave 36 — engagement metrics for a single job posting, surfaced on
 * the COMPANY_ADMIN list / edit views.
 *
 * <ul>
 *   <li>{@code visits} — count of dedup'd anonymous sessions that loaded
 *       the public job page (per {@code (job_id, session_token)}).</li>
 *   <li>{@code interviews} — count of {@code chat_session} rows for this
 *       job where the candidate engaged ≥ 2 messages with the JobFit
 *       chat agent.</li>
 *   <li>{@code applications} — count of {@code job_application} rows for
 *       this job with status ≠ WITHDRAWN and not soft-deleted.</li>
 *   <li>{@code lastVisitAt} — newest visit timestamp; {@code null} when no
 *       visits recorded.</li>
 * </ul>
 *
 * <p>LGPD note: no PII (no IPs, no visitor IDs) leaves the API.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record JobMetricsResponse(
    long visits,
    long interviews,
    long applications,
    OffsetDateTime lastVisitAt
) {}
