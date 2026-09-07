package com.interviewme.dto.job;

import java.time.OffsetDateTime;

public record JobApplicationResponse(
    Long id,
    Long jobPostingId,
    String jobSlug,
    String jobTitle,
    String status,
    String source,
    boolean alreadyExisted,
    OffsetDateTime createdAt
) {}
