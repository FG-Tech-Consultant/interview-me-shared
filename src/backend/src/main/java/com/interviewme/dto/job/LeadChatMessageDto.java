package com.interviewme.dto.job;

import java.time.Instant;

public record LeadChatMessageDto(
    Long id,
    String role,
    String content,
    Instant createdAt
) {}
