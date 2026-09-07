/**
 * Spec 037 — helper for the LLM-failure test harness.
 *
 * Build a header dict that selects one of the five canonical fake
 * behaviors (`ok`, `unavailable`, `timeout`, `garbage`, `slow`) for the
 * upcoming HTTP request.
 *
 * The headers are silently ignored in PROD (the backend filter is gated
 * by `app.test.llm-fake.enabled=true`, defaulting to `false`). They only
 * take effect when `/actuator/info` reports `llmMode: "fake"`.
 *
 * Usage:
 * ```ts
 * import { withLlmBehavior } from '../utils/llmHarness';
 *
 * await request.post('api/v1/jobs/ai/generate-description', {
 *   headers: {
 *     Authorization: `Bearer ${token}`,
 *     ...withLlmBehavior('unavailable'),
 *   },
 *   data: { ... },
 * });
 * ```
 *
 * For the `slow` behavior, the optional `slowMs` parameter sets the
 * server-side sleep duration (clamped to `[0, 30000]` by the backend
 * filter). Default is 1500 ms when omitted.
 */
export type LlmBehavior = 'ok' | 'unavailable' | 'timeout' | 'garbage' | 'slow';

export interface LlmBehaviorOptions {
  /** Server-side sleep in ms; only meaningful for `behavior === 'slow'`. */
  slowMs?: number;
}

/**
 * Returns a header object suitable for spreading into a Playwright
 * `request.post(..., { headers: { ... } })` call.
 *
 * The header names mirror the backend filter:
 *   - `X-Test-Llm-Behavior`: which of the five canonical behaviors to synthesize.
 *   - `X-Test-Llm-Slow-Ms` (optional): sleep duration for `slow`.
 */
export function withLlmBehavior(
  behavior: LlmBehavior,
  options: LlmBehaviorOptions = {},
): Record<string, string> {
  const headers: Record<string, string> = {
    'X-Test-Llm-Behavior': behavior,
  };
  if (typeof options.slowMs === 'number' && Number.isFinite(options.slowMs)) {
    headers['X-Test-Llm-Slow-Ms'] = String(Math.max(0, Math.floor(options.slowMs)));
  }
  return headers;
}

/**
 * Probes `/actuator/info` and returns true when the harness is active
 * (DEV builds with `app.test.llm-fake.enabled=true`). Returns false on
 * PROD builds where the harness is disabled by default.
 *
 * Tests should call this in a `test.beforeAll` or `test.skip` guard so
 * the suite degrades gracefully against PROD or against any DEV build
 * that pre-dates spec 037.
 */
export async function isHarnessActive(
  request: import('@playwright/test').APIRequestContext,
): Promise<boolean> {
  try {
    const response = await request.get('actuator/info');
    if (!response.ok()) return false;
    const body = (await response.json()) as { llmMode?: string };
    return body.llmMode === 'fake';
  } catch {
    return false;
  }
}
