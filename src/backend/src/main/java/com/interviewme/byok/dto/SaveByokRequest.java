package com.interviewme.byok.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body for {@code PUT /api/v1/ai-settings/byok}. The {@code apiKey} field
 * is intentionally redacted in {@link #toString()} so accidental log
 * formatting never echoes plaintext keys.
 *
 * <p>If {@code apiKey} is null/blank AND a row already exists for this
 * user, the existing encrypted key is preserved (allows updating only
 * provider/model/customBaseUrl). If present, it replaces the encrypted
 * value with a freshly-generated IV.
 */
public record SaveByokRequest(
    @NotBlank
    @Pattern(regexp = "^(openai|claude|gemini|custom-openai)$",
             message = "provider must be one of: openai, claude, gemini, custom-openai")
    String provider,

    @NotBlank
    @Size(max = 128)
    String model,

    @Size(max = 512)
    String customBaseUrl,

    @JsonProperty("apiKey")
    String apiKey
) {
    /** Never echo the apiKey, even on error paths. */
    @Override
    public String toString() {
        return "SaveByokRequest{provider=" + provider + ", model=" + model
            + ", customBaseUrl=" + customBaseUrl + ", apiKey=***}";
    }
}
