/**
 * Frontend feature flags.
 *
 * Read from Vite env vars at build time (`VITE_*`). Default OFF for any
 * flag that gates a premium / unfinished surface — flipping the flag on
 * is the only thing required to expose the entry once the matching
 * pricing/tenant-config story ships.
 *
 * Backend has parallel flags in application.yml (e.g.
 * `interviewme.features.ai-prompts-override.enabled`) so a misconfigured
 * frontend cannot bypass the server gate — both layers must agree.
 */

/**
 * Wave 35 / Spec 033 — admin-editable AI prompts override.
 *
 * Premium feature, hidden in the sidebar and gated at the route level
 * unless `VITE_FEATURE_AI_PROMPTS_OVERRIDE=true` at build time. The
 * controller backing the page (`/api/v1/ai-prompts/**`) returns 403
 * when its server-side flag is off, so flipping only the frontend would
 * still produce a non-functional UI.
 */
export function isAiPromptsOverrideEnabled(): boolean {
  // Vite resolves `import.meta.env.VITE_*` at build time; missing env
  // var becomes `undefined`. Compare against the literal string 'true'
  // so any other value (false, '0', '', undefined) keeps the gate
  // closed.
  return import.meta.env.VITE_FEATURE_AI_PROMPTS_OVERRIDE === 'true';
}
