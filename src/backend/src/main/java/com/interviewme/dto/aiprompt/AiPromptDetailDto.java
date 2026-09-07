package com.interviewme.dto.aiprompt;

import com.interviewme.model.AiPromptSlot;

import java.time.OffsetDateTime;

/**
 * Wave 35 / Spec 033 — full prompt detail for a single slot.
 *
 * <p>Always returns the platform default ({@code defaultPrompt}) for the slot.
 * If the tenant has an override, {@code overridePrompt} + {@code updatedAt}
 * are populated; otherwise both are null.
 */
public record AiPromptDetailDto(
    AiPromptSlot slot,
    String defaultPrompt,
    String overridePrompt,
    OffsetDateTime updatedAt,
    Long updatedBy
) {}
