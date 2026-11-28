package com.interviewme.dto.job;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * Request DTO for {@code POST /api/v1/jobs/ai/generate-description}.
 *
 * <p>Pre-existing fields ({@code experienceLevel}, {@code workModel},
 * {@code requiredSkills}, {@code additionalContext}) preserved for
 * backward compatibility with v1.41.x callers.
 *
 * <p>Wave 31 additions (all optional, server-side validated):
 * <ul>
 *   <li>{@code seedContext} — free-form recruiter paste, hard-capped at
 *       2000 chars; wrapped in {@code [USER_CONTEXT_BEGIN]/END} markers
 *       in the prompt with explicit injection-guard instructions.
 *   <li>{@code roleFamily}, {@code seniority} — wizard step 2 picker.
 *   <li>{@code countryIso2}, {@code admin1Code} — wizard step 3 location.
 *   <li>{@code salaryCurrency}, {@code salaryMin}, {@code salaryMax} —
 *       wizard step 4 (recruiter-set band, fed back into the prompt as
 *       grounding context).
 * </ul>
 */
public record AiJobDescriptionRequest(
    @NotBlank String title,
    String experienceLevel,
    String workModel,
    List<String> requiredSkills,
    String additionalContext,
    // ── Wave 31 additions ──
    @Size(max = 2000, message = "context_too_long") String seedContext,
    String roleFamily,
    String seniority,
    @Pattern(regexp = "[A-Z]{2}") String countryIso2,
    String admin1Code,
    @Pattern(regexp = "[A-Z]{3}") String salaryCurrency,
    Integer salaryMin,
    Integer salaryMax,
    /**
     * Optional explicit output language for the generated description.
     * When present, overrides {@code LocaleResolverService} (which falls
     * back to {@code 'en'} when company.locale is null — the case Fernando
     * hit on 2026-05-08 where a PT-BR recruiter got an EN description).
     * Accepted: {@code pt-BR}, {@code en}, {@code es} (Spec 061).
     */
    @Pattern(regexp = "(pt-BR|en|es)") String outputLocale
) {}
