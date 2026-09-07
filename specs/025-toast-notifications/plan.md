# Plan 025 — Toast Notifications (notistack)

**Spec:** specs/025-toast-notifications/spec.md
**Wave:** 33
**Type:** Frontend-only UX migration (no backend, no DB)

---

## 1. Approach

Three-phase rollout:

- **Phase A — Infra (sequential, ~20 min).** Install dep, mount provider, build `useToast` hook, seed i18n keys. Single agent, single commit candidate. Blocks Phase B.
- **Phase B — Page/Component migrations (parallel-safe per file, ~60-90 min).** Each task = one file. Replace `useState<…>` + `<Alert>` with `useToast` calls. Each file is ~5-10 LOC delta. Two agents can work in parallel as long as each owns one file at a time.
- **Phase C — Cleanup + tests (~20 min).** Grep audit for stragglers, drop dead imports, fix E2E selectors, version bump, build, deploy.

**Why this order.** Phase A is infrastructure — every Phase B task imports from `useToast`, so the hook must exist first. Phase B tasks are independent because each touches one file and produces local changes only (no shared state, no shared component edits). Phase C runs last because the grep audit needs all migrations done.

---

## 2. Modules touched

### Frontend only (no backend / no Liquibase)

**New file:**
- `frontend/src/hooks/useToast.ts`

**Modified:**
- `frontend/package.json` (+`package-lock.json`)
- `frontend/src/App.tsx`
- `frontend/src/i18n/en.json` (or equivalent — verify path during Phase A)
- `frontend/src/i18n/pt-BR.json`
- 13 page files (see spec Section 7)
- 12 component files (see spec Section 7)

**Untouched:**
- All `backend/`, `sboot/`, `ai-chat/`, `billing/`, `common/`, `exports/`, `linkedin/` modules.
- Any DB changelog.
- Any `*.spec.ts` config (only test files themselves get touched if data-testid moves).

---

## 3. API contracts

**N/A** — pure frontend feature. No new endpoints, no contract changes.

---

## 4. Liquibase

**N/A** — no DB changes.

---

## 5. Test strategy

### Unit tests (frontend)
- `frontend/src/hooks/__tests__/useToast.test.ts` — verify each variant (success/error/warning/info) calls `enqueueSnackbar` with the right `variant` option. Mock `notistack.useSnackbar`. ~40 LOC test file.
- Verify error variant overrides `autoHideDuration` to 6000.

### E2E (interview-me-test-prj)

Two impact patterns:

1. **Tests that locate by text** (e.g. `await expect(page.getByText('Profile updated')).toBeVisible()`) — keep working. Toast renders the i18n string as text; just lives inside the notistack container.
2. **Tests that locate by data-testid on Alert** — break. Examples:
   - `data-testid="login-error-alert"` (LoginPage test)
   - `data-testid="company-profile-backend-error"` (CompanyProfilePage test)
   - `data-testid="user-agent-name-error"` (SettingsPage test)
   - `data-testid="byok-failed-banner"` — STAYS as Alert, no test impact.

   **Resolution:** pass `data-testid` through `enqueueSnackbar` options. notistack supports custom `SnackbarProps`:
   ```typescript
   toast.error(msg, { SnackbarProps: { 'data-testid': 'login-error-alert' } });
   ```
   Document this pattern in `useToast` JSDoc. Tasks list updates per-page test fixtures only when needed.

3. **New E2E** — add one smoke test in `interview-me-test-prj/tests/smoke.spec.ts` that:
   - Logs in to dev environment.
   - Navigates to CompanyProfilePage (or any migrated surface).
   - Clicks Save.
   - Asserts a `notistack-snackbar` (notistack adds class `notistack-MuiContent-success`) is visible at viewport bottom-right within 1s.
   - This guards the Phase A infra wiring.

### Manual smoke (DEV)
For each migrated page, manually:
- Trigger success → see green toast bottom-right.
- Trigger error (e.g. submit invalid form) → see red toast, persists 6s.
- Trigger N actions in 1s → toasts stack (max 3 visible).
- Resize to mobile width → toast doesn't cover primary CTA.

---

## 6. Architecture decisions (no full ADR — small scope)

- **Provider placement.** `<SnackbarProvider>` mounts inside `<ThemeProvider>`, above `<BrowserRouter>`. This guarantees:
  - Toasts pick up MUI theme colors (matching the rest of the app).
  - `useToast` is available in every route component.
  - Toasts persist across route changes (notistack queue is provider-scoped).
- **Hook colocation.** `frontend/src/hooks/useToast.ts` (not `frontend/src/utils/`) — it's a hook, lives with hooks. There is no existing `hooks/` dir today; create it. Future hooks land here.
- **i18n key namespace.** Use `common.*` (top-level shared namespace, matches existing `common.cancel`, `common.save` etc. that the codebase already uses). No new namespace.
- **Variant→duration mapping** lives inside `useToast`, NOT at call sites. Call sites stay 1-line.

---

## 7. Risks during execution

- **Test selector breakage** (R-3 from spec). Mitigated by passing `data-testid` through `SnackbarProps`. Tasks Phase 3 includes a sweep.
- **Multi-fire success on wizards** (R-1). Implementer must read each migrated file end-to-end, not just the line numbers; understand WHEN `setSuccess(true)` fires. Documented in Phase B task descriptions.
- **MUI v5 + notistack v3 peer dep.** notistack v3 requires `@mui/material >= 5.0.0`. We're on `^5.15.0` — fine.

---

## 8. Rollout

1. **Phase A → A.1 → A.2 → A.3** completed locally; `npm run build` clean; `npm run lint` clean.
2. **Phase B** parallel agents migrate pages/components; each agent commits per file or per logical group.
3. **Phase C** grep audit + test sweep + version bump.
4. **Build:** `cd interview-me-prj && bash buildImage.sh` (PATCH bump: 1.45.0 → 1.45.1).
5. **Deploy DEV:** `cd others/docker && docker compose up -d`.
6. **Manual smoke** every migrated surface on `https://dev-apps.fhgomes.com/interviewme-app/`.
7. **Commit + push.**
8. **Ask Fernando** for PROD approval. If approved → `cd interview-me-prj && docker compose up -d`.

---

## 9. Estimated wall-clock

- **Single agent end-to-end:** ~2.5 h (20 min infra + 90 min migrations + 20 min cleanup + 20 min build/deploy).
- **Two parallel agents** (one infra+cleanup, one migrations; or both migrating different files post-infra): ~1.5 h total.
- **Spec→implementation handoff overhead:** negligible; this plan + tasks list is enough for a single dev/agent to execute without re-reading the codebase.

---

## 10. Definition of done

- [ ] `npm run build` clean in `frontend/`.
- [ ] `npm run lint` clean in `frontend/`.
- [ ] All AC-1 through AC-15 checked.
- [ ] DEV smoke passes on CompanyProfilePage (the trigger surface) — Fernando re-tests his original Wave 27 flow.
- [ ] No regression in any existing E2E suite (`cd interview-me-test-prj && TEST_ENV=dev npx playwright test`).
- [ ] Version bumped in both `gradle.properties` and `frontend/package.json` to 1.45.1.
- [ ] Spec section "Out of scope" honoured — zero migrated Alerts that should have stayed.
