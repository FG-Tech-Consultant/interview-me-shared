# Tasks: Test-Mode Guardrail Toggles + Full Final-Prompt Visibility

**Feature ID:** 045 · **Spec:** [spec.md](./spec.md) · **Plan:** [plan.md](./plan.md)

## Phase 1 — Backend
- **T-001** — `ChatRequest`: add `List<String> disabledGuardrails`; chain compat constructors with `null`.
- **T-002** — `ChatService`: `buildSystemPrompt(profile, ctx, Set<String> disabled)` gating the 7 blocks via `isOn(key)`; compute `disabled` (test-mode gate) in `doProcess`; `addWarning("guardrailsDisabled:…")` when non-empty. Depends: T-001.
- **T-003** — `RagTrace`: bump `PROMPT_MAX` 24_000 → 200_000 (full prompt in test-mode console). `[P]`
- **T-004** — Backend compile: `./gradlew :sboot:bootJar -x test`. Depends: T-001..T-003.

## Phase 2 — Frontend
- **T-005** — `types/chat.ts`: `GUARDRAIL_KEYS` const + `disabledGuardrails?` on `ChatRequest`. `[P]`
- **T-006** — `ChatWidget`: `disabledGuardrails` state; pass to `ChatPanel` + `useChat`. Depends: T-005.
- **T-007** — `ChatPanel`: guardrail checkbox group (test mode), `data-testid="rag-guardrail-<key>"`. Depends: T-006.
- **T-008** — `useChat` + `chatApi`: thread `disabledGuardrails` into BOTH `sendMessage` and `sendMessageStream`. Depends: T-005.
- **T-009** — i18n `testMode.guardrails.*` (en + pt-BR). `[P]`
- **T-010** — Frontend typecheck `tsc --noEmit`. Depends: T-005..T-009.

## Phase 3 — Tests, build, DEV
- **T-011** — E2E `guardrail-toggles.spec.ts`: uncheck `scope` → finalprompt lacks the scope sentence; all-on → present. DEV only. Depends: deploy.
- **T-012** — Bump v1.81.0; build; deploy DEV; verify `/actuator/info`. Depends: T-004, T-010.
- **T-013** — Smoke + T-011 against DEV. Depends: T-012.
- **T-014** — Commit + push; **confirm before PROD**. Depends: T-013.
