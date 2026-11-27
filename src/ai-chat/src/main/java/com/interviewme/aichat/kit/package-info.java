/**
 * fhg-kit alignment (wave 1, 2026-10-25) — the adapters that bind InterviewMe's
 * LLM usage ledger to the shared {@code io.github.fhgomes:fhg-kit-llm} types.
 *
 * <ul>
 *   <li>{@link com.interviewme.aichat.kit.LlmUsageEventRecorder} — the one
 *       {@code AiUsageRecorder}: maps a kit {@code AiUsageEvent} onto the
 *       {@code llm_usage_event} row exactly as Spec 043/049/050 wrote it.</li>
 *   <li>{@link com.interviewme.aichat.kit.LlmPriceTables} — builds the kit
 *       {@code InMemoryPriceTable} from {@code ai.pricing} (application.yml).</li>
 *   <li>{@link com.interviewme.aichat.kit.PrefixFallbackPriceTable} — keeps the
 *       pre-kit lenient prefix match as a documented, deprecated fallback.</li>
 *   <li>{@link com.interviewme.aichat.kit.LlmModelRefs} — {@code ModelRef}
 *       construction that tolerates the blanks the kit rejects.</li>
 * </ul>
 *
 * <p>Semantics are unchanged in this wave: success-only rows, same columns, same
 * values, same {@code REQUIRES_NEW} write, same Micrometer meters. The ledger of
 * what moved and what is observably different lives in
 * {@code docs/ai/port-ledger.md}.
 */
package com.interviewme.aichat.kit;
