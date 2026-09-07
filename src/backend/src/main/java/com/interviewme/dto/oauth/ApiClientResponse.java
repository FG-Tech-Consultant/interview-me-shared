package com.interviewme.dto.oauth;

import java.time.OffsetDateTime;
import java.util.Set;

public record ApiClientResponse(
    Long id,
    String clientId,
    String name,
    Set<String> scopes,
    OffsetDateTime createdAt,
    OffsetDateTime lastUsedAt,
    OffsetDateTime revokedAt
) {}
