package com.interviewme.byok.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body for {@code POST /api/v1/ai-settings/byok/test}. All fields are
 * required because the test endpoint never reads from the saved row —
 * the full triple is supplied per-request, used once, and discarded.
 */
public record TestConnectionRequest(
    @NotBlank
    @Pattern(regexp = "^(openai|claude|gemini|custom-openai)$",
             message = "provider must be one of: openai, claude, gemini, custom-openai")
    String provider,

    @NotBlank
    @Size(max = 128)
    String model,

    @Size(max = 512)
    String customBaseUrl,

    @NotBlank
    String apiKey
) {
    @Override
    public String toString() {
        return "TestConnectionRequest{provider=" + provider + ", model=" + model
            + ", customBaseUrl=" + customBaseUrl + ", apiKey=***}";
    }
}
