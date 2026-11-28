package com.interviewme.event;

import java.time.Instant;

/**
 * @param locale Spec 061 follow-up — the register request's UI-language hint, normalized to
 *               {@code en | pt-BR | es}; {@code null} when absent/unsupported (welcome e-mail
 *               falls back to English)
 */
public record UserRegisteredEvent(
        Long userId,
        Long tenantId,
        String email,
        String tenantName,
        Instant timestamp,
        String locale
) {}
