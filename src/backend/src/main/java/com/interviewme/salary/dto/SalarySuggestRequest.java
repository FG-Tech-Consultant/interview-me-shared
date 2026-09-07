package com.interviewme.salary.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Wave 31 — request body for {@code POST /api/v1/jobs/suggest-salary}.
 *
 * <p>{@code currency} is optional. When present, the LLM prompt asks for
 * the suggestion in that currency. When absent, the LLM is instructed
 * to pick the local currency for {@code countryIso2}.
 */
public record SalarySuggestRequest(
    @NotBlank String roleFamily,
    @NotBlank String seniority,
    @NotBlank @Pattern(regexp = "[A-Z]{2}") String countryIso2,
    String admin1Code,
    @NotBlank String workModel,
    @Pattern(regexp = "[A-Z]{3}") String currency
) {}
