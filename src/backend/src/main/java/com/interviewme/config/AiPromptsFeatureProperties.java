package com.interviewme.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Wave 35 / Spec 033 — feature flag for the admin-editable AI prompts page.
 *
 * <p>Premium feature gate (Fernando 2026-05-06 product call). Default OFF in
 * every environment. The matching frontend gate is
 * {@code VITE_FEATURE_AI_PROMPTS_OVERRIDE} read in
 * {@code src/frontend/src/config/featureFlags.ts}.
 *
 * <p>Override per-environment with the env var
 * {@code INTERVIEWME_FEATURES_AI_PROMPTS_OVERRIDE_ENABLED=true}. Both layers
 * must agree — the controller returns 403 when this is false even if the
 * frontend was built with the flag on.
 *
 * <p>The controller, resolver, and prompt defaults remain wired in so that
 * flipping the flag on is the only thing required to expose the surface
 * later (e.g. for a paying design-partner tenant).
 */
@Data
@Component
@ConfigurationProperties(prefix = "interviewme.features.ai-prompts-override")
public class AiPromptsFeatureProperties {

    /**
     * Master switch. When false, every endpoint on
     * {@code /api/v1/ai-prompts/**} returns 403 + {@code feature_disabled}.
     */
    private boolean enabled = false;
}
