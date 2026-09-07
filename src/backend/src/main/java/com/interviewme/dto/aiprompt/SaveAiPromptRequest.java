package com.interviewme.dto.aiprompt;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Wave 35 / Spec 033 — body for PUT /api/v1/ai-prompts/{slot}.
 */
public record SaveAiPromptRequest(
    @NotBlank @Size(max = 4096) String promptText
) {}
