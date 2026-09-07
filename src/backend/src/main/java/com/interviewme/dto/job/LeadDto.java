package com.interviewme.dto.job;

import java.time.OffsetDateTime;
import java.util.List;

public record LeadDto(
    Long id,
    Long jobPostingId,
    String jobTitle,
    String jobSlug,
    String candidateName,
    String candidateEmail,
    String status,
    String source,
    Integer fitScore,
    List<String> matchedSkills,
    List<String> gapSkills,
    String phone,
    String linkedin,
    List<String> otherLinks,
    String notes,
    String chatSessionToken,
    OffsetDateTime createdAt,
    OffsetDateTime updatedAt
) {}
