# Spec 033 — Tenant-Editable AI Prompts (Admin UI)

**Wave target:** 35 — admin UX
**Status:** spec only (plan + tasks deferred until Fernando approves)
**Author:** Claude (drafted from Fernando's request 2026-05-06)

> **Status update 2026-05-06:** feature flagged off pending premium-tier launch. Code shipped (backend resolver + 6 default prompts + admin UI + 3 e2e tests), sidebar entry hidden, route guarded. Both layers gate on a feature flag — frontend `VITE_FEATURE_AI_PROMPTS_OVERRIDE` (build time) and backend `interviewme.features.ai-prompts-override.enabled` (runtime). Default OFF in DEV + PROD. Flip both to `true` per-tenant when premium tier ships; controller, defaults, and resolver remain wired in so no code changes are required to expose the surface.

---

## Problem

Every AI flow on the platform (job description generation, salary suggestion, fit-chat persona, agent name disambiguation, future LinkedIn post draft) is currently driven by a **hardcoded system prompt** living inside a Java service (`JobPostingAiService.buildSystemPrompt()`, `JobFitChatService.buildJobFitSystemPrompt(...)`, etc.). To tweak any of them, a developer has to ship a release — recruiters have no way to adjust tone, structure, language ratio (EN vs PT-BR mix), or domain-specific phrasing.

This blocks two things Fernando wants:

1. **Tenant differentiation** — a healthcare tenant phrasing the chat persona differently from a fintech tenant. Today they all sound the same.
2. **Iterating on prompts without a deploy** — the LinkedIn post generator (spec 034) and other AI flows shouldn't be locked behind a release cadence.

## ICP fit

- **C5 / C9 — Hiring Manager / Talent Ops Lead**: wants to control the platform's voice for their company. Today they can only edit `tagline`, `agentName`, and `brandColor`. Adding prompt control is a natural extension.
- **D7 — Power user / agent builder**: an obvious "feels like real software" feature; competitors (Gupy, Lever, Greenhouse) lock prompt control to their own back-office.

## User stories

| ID | Priority | Story |
|---|---|---|
| US-1 | P1 | As a COMPANY_ADMIN, I open `/admin/ai-prompts` and see a list of every customizable prompt slot (job description, salary explainer, fit-chat persona, agent disambiguation, LinkedIn post draft) with a status indicator: **Default** vs **Customized**. |
| US-2 | P1 | I click any slot, see the current prompt (default or my override), and an editor with a "Reset to default" button. |
| US-3 | P1 | I save my override; subsequent AI calls for my tenant pick it up immediately (no restart, no cache TTL > 60s). |
| US-4 | P1 | I delete my override; the slot returns to the platform default. |
| US-5 | P2 | I see the "default" prompt as a read-only reference next to my override editor (diff-style if I'm editing). |
| US-6 | P2 | The editor shows variable hints for each slot (e.g. `{title}`, `{senioritry}`, `{stack}`, `{contactEmail}`, `{jobUrl}`) and warns if my override drops a required variable. |
| US-7 | P3 | A test-run pane: I paste sample input, click "Test", get the AI output without persisting anything (cost: 1 coin per test, normal billing). |
| US-8 | P2 | If contrast/profanity/length validation fails (>4 KB prompt, profanity hit, missing required variable), the save is rejected with a field-level error. |
| US-9 | P3 | An audit row is written every time a prompt is created/updated/reset (Wave 28 audit log). |

## Acceptance criteria

| # | Given | When | Then |
|---|---|---|---|
| AC-1 | A tenant has no override for `JOB_DESCRIPTION` | They call `POST /api/v1/jobs/ai/generate-description` | The platform default prompt is used |
| AC-2 | A tenant has an override for `JOB_DESCRIPTION` | They call the same endpoint | The override is used; output respects the override's tags |
| AC-3 | An override drops the `[DESCRIPTION]` tag | Admin tries to save | Save returns 400 + field-level error "missing required tag DESCRIPTION" |
| AC-4 | An admin saves a 5,000-char prompt | (size > 4 KB cap) | Save returns 400 + "prompt exceeds max length" |
| AC-5 | An admin runs the test pane | (with valid sample) | The wallet is debited 1 coin (normal billing path); output is not persisted |
| AC-6 | An override exists | Admin clicks "Reset to default" | The DB row is deleted; subsequent calls use the default |
| AC-7 | Cross-tenant access | Admin A tries `GET /api/v1/ai-prompts/{slotId}` for tenant B's slot | 404 |
| AC-8 | Prompt referencing `{jobUrl}` for `JOB_DESCRIPTION` slot (which doesn't expose that var) | Save attempt | Warning (not blocker) "variable {jobUrl} not provided for this slot" |

## Surface area

### New backend

- New table `ai_prompt_override` — `(tenant_id, slot_id, prompt_text, updated_by, updated_at)`. Composite unique on `(tenant_id, slot_id)`.
- Enum `AiPromptSlot` — `JOB_DESCRIPTION`, `SALARY_EXPLAINER`, `FIT_CHAT_PERSONA`, `AGENT_DISAMBIGUATION`, `LINKEDIN_POST_DRAFT` (extensible).
- New service `AiPromptResolverService` — `resolve(tenantId, slot)` returns override or default. Cache: Caffeine, 60s TTL, evicted on save/delete.
- New REST under `/api/v1/ai-prompts`:
  - `GET /` list slots + override status
  - `GET /{slot}` get default + (if exists) override
  - `PUT /{slot}` save override (body = prompt text)
  - `DELETE /{slot}` reset
  - `POST /{slot}/test` dry-run (debits 1 coin, returns output, no persistence)
- All services that build a system prompt (`JobPostingAiService`, `JobFitChatService`, `ApplicationChatService`, future LinkedIn post service) call `aiPromptResolverService.resolve(tenantId, slot)` instead of returning a hardcoded string.
- Liquibase migration: `yyyyMMddHHmmss-create-ai-prompt-override.xml`.

### New frontend

- New route `/admin/ai-prompts` (admin-only).
- `AiPromptsPage` lists slots in a sidebar (title, status chip).
- Right pane: editor with default reference (read-only) + override editor (Monaco or `<TextField multiline rows={20}>`); variable hints below; "Save", "Reset", "Test" buttons.
- i18n en + pt-BR (`aiPrompts` namespace).

### E2E

- POM `e2e/src/pages/AiPromptsAdminPage.ts`.
- 6 tests: list shows defaults; save override; override applies on next AI call; test-pane debits 1 coin; reset removes override; cross-tenant 404.

## Out of scope (v1.0)

- ❌ Prompt versioning / history (just current value + reset-to-default).
- ❌ Prompt sharing across tenants.
- ❌ A/B testing two prompts for the same slot.
- ❌ Multi-language prompts per slot (admin can write multilingual prompt themselves).
- ❌ Variable type validation beyond presence (e.g. enforcing `{senioritry} ∈ {junior, mid, senior}` — out of scope).
- ❌ AST-level prompt linting.

## Success metrics

- **Activation**: % of tenants who customize at least one slot within 30 days of GA.
- **Stickiness**: median # of slots customized per active tenant.
- **Output quality**: complaint rate (NPS dip) after a tenant customizes — if higher than baseline, our defaults were better.
- **Cost**: average tokens per AI call before/after customization (a chatty override means more tokens billed).

## Open questions

1. Should overrides be **scoped per-language** (one override for EN, another for PT-BR) or one override that the admin writes multilingual?
2. Test-pane: 1 coin per test (always platform-pay) or use BYOK if configured (free for the tenant)?
3. Audit row: do we capture the full prompt text in the audit (4 KB × N admins × N slots = potentially huge) or just a hash + length?
4. Default prompts source-of-truth: keep them in Java code (current pattern, embedded `"""..."""`) or move them to a YAML file (`application.yml`-style) for non-deploy edits?
5. Should we expose a "platform-recommended override" library (curated examples) so first-time admins can start from a known-good template?

## Deps + sequencing

- **Pre-req**: Wave 24 BYOK in PROD ✓ (already in v1.42.0 — for question #2 about test-pane billing).
- **Pre-req**: Wave 28 audit log (spec 020) ⚠️ for US-9 (audit row). Phase 1 (audit log only) is in the queue. AC-9 can be deferred if 020 not yet shipped.
- **Co-spec**: Spec 034 (LinkedIn post draft) consumes the new `LINKEDIN_POST_DRAFT` slot — best to ship 033 first or together.

---

**Estimated scope**: ~22h (backend ~10h, frontend ~9h, e2e ~3h).
