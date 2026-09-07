package com.interviewme.dto.oauth;

import java.time.OffsetDateTime;
import java.util.Set;

public record ApiClientCreatedResponse(
    Long id,
    String clientId,
    String clientSecret,
    String name,
    Set<String> scopes,
    OffsetDateTime createdAt
) {}
