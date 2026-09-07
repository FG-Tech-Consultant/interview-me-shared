package com.interviewme.dto.aiprompt;

import com.interviewme.model.AiPromptSlot;

import java.time.OffsetDateTime;

/**
 * Wave 35 / Spec 033 — slot summary returned by GET /api/v1/ai-prompts.
 *
 * @param slot           Enum value (also the URL path segment).
 * @param customized     true if the tenant has saved an override.
 * @param updatedAt      When the override was last saved (null if no override).
 * @param promptLength   Length of the override prompt text (0 if no override).
 */
public record AiPromptSlotDto(
    AiPromptSlot slot,
    boolean customized,
    OffsetDateTime updatedAt,
    int promptLength
) {}
