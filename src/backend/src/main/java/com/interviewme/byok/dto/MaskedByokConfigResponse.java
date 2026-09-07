package com.interviewme.byok.dto;

import java.time.Instant;

/**
 * Public-facing read response for BYOK endpoints. Never contains the
 * plaintext or ciphertext API key — clients only see whether one is
 * stored ({@code hasApiKey}) plus the metadata they need to render the
 * settings form.
 */
public record MaskedByokConfigResponse(
    String provider,
    String model,
    String customBaseUrl,
    boolean hasApiKey,
    String lastTestStatus,
    Instant lastTestAt,
    String lastTestError,
    Instant updatedAt
) {}
