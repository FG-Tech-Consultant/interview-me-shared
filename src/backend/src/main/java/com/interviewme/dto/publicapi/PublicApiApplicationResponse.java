package com.interviewme.dto.publicapi;

import java.time.OffsetDateTime;
import java.util.List;

public record PublicApiApplicationResponse(
    Long id,
    Long jobPostingId,
    String candidateName,
    String candidateEmail,
    String status,
    String source,
    Integer fitScore,
    List<String> matchedSkills,
    List<String> gapSkills,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
