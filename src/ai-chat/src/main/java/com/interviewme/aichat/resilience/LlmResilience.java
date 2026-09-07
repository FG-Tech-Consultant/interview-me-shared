package com.interviewme.aichat.resilience;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Spec 038 — LLM resilience contract marker.
 *
 * <p>Required on every {@code @RestController} method whose call graph reaches
 * {@code LlmRouterService} / {@code ByokAwareLlmRouter}. Compliance is
 * enforced by {@code LlmResilienceContractValidator} at
 * {@code ContextRefreshedEvent} time. Phase 1 ships the validator in WARN-only
 * mode; Phase 2 flips the {@code app.llm-resilience.validator.fail-on-unmarked}
 * property to {@code true} once every existing endpoint has been annotated.</p>
 *
 * <p>The choice is binary:
 * <ul>
 *   <li>{@link LlmResilienceMode#GRACEFUL_FALLBACK} — service catches
 *       {@code LlmUnavailableException} itself and returns a degraded DTO
 *       (HTTP 200 with a {@code source} field identifying the degraded
 *       mode). The response NEVER bubbles 5xx to the caller. Frontend
 *       branches on the {@code source} field, not HTTP status.</li>
 *   <li>{@link LlmResilienceMode#BUBBLE_503} — service lets the
 *       {@code LlmUnavailableException} bubble; {@code GlobalExceptionHandler}
 *       maps it to HTTP 503 with a {@code Retry-After} header (default 30s,
 *       overridable per endpoint via {@link #retryAfterSeconds()}).</li>
 * </ul>
 *
 * <p>Per Plan §3.1, the annotation lives in {@code ai-chat} so any controller
 * (in {@code backend/}, {@code linkedin/}, {@code exports/}, …) can import it
 * without a new dependency cycle.</p>
 *
 * <p>Example:</p>
 * <pre>
 *   &#064;PostMapping("/api/v1/jobs/suggest-salary")
 *   &#064;LlmResilience(
 *       value = LlmResilienceMode.GRACEFUL_FALLBACK,
 *       rationale = "wizard must complete; manual entry valid UX"
 *   )
 *   public SalarySuggestion suggest(...) { ... }
 * </pre>
 *
 * <p>Single-element shorthand also works: {@code @LlmResilience(GRACEFUL_FALLBACK)}.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface LlmResilience {

    /** Required — the failure-mode contract this endpoint promises. See {@link LlmResilienceMode}. */
    LlmResilienceMode value();

    /**
     * For {@link LlmResilienceMode#BUBBLE_503} endpoints, the value emitted on
     * the {@code Retry-After} response header (RFC 9110 §10.2.3 integer form).
     * Default 30 seconds. Per-endpoint tiers per ADR-008:
     * <ul>
     *   <li>chat surfaces — 10s</li>
     *   <li>default (drafts, slack-style writes) — 30s</li>
     *   <li>exports / heavy generation — 60s</li>
     * </ul>
     * Ignored for {@link LlmResilienceMode#GRACEFUL_FALLBACK} (which never emits 503).
     */
    int retryAfterSeconds() default 30;

    /**
     * Free-text rationale, copied verbatim from the ADR-008 audit table row.
     * Doubles as inline documentation: a reviewer sees the policy choice and
     * the reason without leaving the file.
     */
    String rationale() default "";
}
