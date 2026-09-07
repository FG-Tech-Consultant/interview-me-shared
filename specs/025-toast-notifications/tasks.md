# Tasks 025 — Toast Notifications (notistack)

**Spec:** specs/025-toast-notifications/spec.md
**Plan:** specs/025-toast-notifications/plan.md
**Wave:** 33

Complexity legend: **S** = ≤15 min · **M** = 15-45 min · **L** = >45 min
Parallel-safe: tasks marked `[P]` can run concurrently with other `[P]` tasks in the same phase as long as each agent owns a distinct file.

---

## Phase 0 — Infra setup (sequential, ~25 min)

### T-0.1 — Add notistack dependency · S
- **File:** `frontend/package.json`
- **Action:** Add `"notistack": "^3.0.1"` under `dependencies`. Run `npm install` (regenerates `package-lock.json`).
- **Acceptance:** `npm ls notistack` shows v3.x; `npm run build` still passes.
- **Depends on:** none.

### T-0.2 — Create useToast hook · S
- **File (new):** `frontend/src/hooks/useToast.ts`
- **Action:** Implement the hook per spec Section 1 (Design Notes). Export `useToast` named export. Add JSDoc explaining the optional `SnackbarProps['data-testid']` pattern for E2E selectors.
- **Acceptance:** `tsc --noEmit` clean; hook returns `{ success, error, warning, info }` with correct typings; error variant defaults to 6000ms autoHide.
- **Depends on:** T-0.1.

### T-0.3 — Mount SnackbarProvider in App.tsx · S
- **File:** `frontend/src/App.tsx`
- **Action:** Import `SnackbarProvider` from `notistack`. Wrap the `<BrowserRouter>` (inside `<ThemeProvider>`) with:
  ```tsx
  <SnackbarProvider
    maxSnack={3}
    anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }}
    autoHideDuration={4000}
  >
    <BrowserRouter ...>...</BrowserRouter>
  </SnackbarProvider>
  ```
- **Acceptance:** App renders; toasts from any route appear at bottom-right; visual smoke (manual click any migrated page later confirms).
- **Depends on:** T-0.1.

### T-0.4 — Add i18n keys (en + pt-BR) · S
- **Files:** `frontend/src/i18n/en.json` (or wherever `common.*` lives — verify path during T-0.4), `frontend/src/i18n/pt-BR.json`.
- **Action:** Add the 7 keys from spec Section 7 i18n table (`common.saved`, `common.savingFailed`, `common.changesNotSaved`, `common.copied`, `common.copyFailed`, `common.deleted`, `common.actionFailed`).
- **Acceptance:** Both locales have the same key set; no missing-key console warnings.
- **Depends on:** none (can run in parallel with T-0.1/T-0.2/T-0.3 actually, but list as last in Phase 0 so Phase B can assume keys exist).

---

## Phase 1 — Page migrations (parallel-safe per file, ~75 min)

Each task: read the file, identify the action-feedback Alert(s), replace with `toast.*` call, drop dead state, drop unused `Alert` import if last usage. Each PR-style commit can group 2-3 closely related files.

### T-1.1 [P] — CompanyProfilePage.tsx · S
- Lines 170-171. Replace `success` Alert with `toast.success(t('common.saved'))`; replace `backendError` Alert with `toast.error(backendError)`. Remove `success` state + 3-second timeout. Keep `backendError` state ONLY if used elsewhere; otherwise remove.
- **Trigger:** This is the file Fernando complained about — verify success toast appears bottom-right after Save.

### T-1.2 [P] — SettingsPage.tsx · M
- Lines 393, 398, 526, 532, 662, 668. Three independent feedback pairs (agent name save, AI provider save, BYOK save). Replace each pair with `toast.success` / `toast.error`. Remove `aiSaveSuccess`, `aiSaveError`, `byokSaveSuccess`, `byokSaveError` states (and the corresponding agent-name states).
- **DO NOT TOUCH:** line 564 (`byok-failed-banner` — persistent), line 652 (BYOK info), line 726 (form-error inline Alert).

### T-1.3 [P] — LoginPage.tsx · S
- Line 147. Replace error Alert with `toast.error(...)`. **DO NOT TOUCH** line 154 (session-context Alert — persistent).
- Add `data-testid` to toast via `SnackbarProps` to preserve `login-error-alert` selector for E2E.

### T-1.4 [P] — RegisterPage.tsx · S
- Line 97. Replace error Alert with `toast.error(...)`. Drop local error state if only used here.

### T-1.5 [P] — CompanyRegisterPage.tsx · S
- Line 84. Replace error Alert with `toast.error(...)`. Drop `error` state.

### T-1.6 [P] — JobPostingFormPage.tsx · S
- Line 157. Replace error Alert with `toast.error(...)`. Drop `error` state. Mutations onError callbacks now call `toast.error('...')` directly.

### T-1.7 [P] — AdminPage.tsx · S
- Line 361. Replace test-email-result Alert with `toast.success/error` based on `testEmailResult.type`. Drop `testEmailResult` state.
- **DO NOT TOUCH** lines 227, 320, 405 (load-error / empty-state).

### T-1.8 [P] — LinkedInAnalyzerPage.tsx · S
- Line 190. Replace analyze error Alert with `toast.error(...)`.

### T-1.9 [P] — VisitorsPage.tsx · S
- Line 246. Replace `revealError` Alert with `toast.error(revealError)`. Drop `revealError` state if not displayed elsewhere.
- **DO NOT TOUCH** lines 119, 154 (load-error / empty-state).

### T-1.10 [P] — CompanyLeadsPage.tsx · S
- Line 258. Replace drawer status error Alert with `toast.error(...)`.
- **DO NOT TOUCH** lines 111 (load error), 360 (persistent transcript-warning).

### T-1.11 [P] — ExportsPage.tsx · S
- Line 121. Replace error Alert with `toast.error(...)`.

### T-1.12 [P] — LinkedInInboxPage.tsx · S
- Line 158. Replace error Alert with `toast.error(...)`.

### T-1.13 [P] — oauth2/ConsentPage.tsx · S
- Line 101. Replace consent error Alert with `toast.error(t('consent.error'))`. Drop `error` state.

### T-1.14 [P] — components/profile/ProfileForm.tsx · S
- Lines 109, 113. Save success → `toast.success(t('form.saveSuccess'))`. Save error → `toast.error(...)`. Verify line 113 is submit-error (migrate) vs load-error (skip) by reading the surrounding logic before editing.

### T-1.15 [P] — components/profile/LanguageList.tsx · S
- Line 110. Save success Alert → `toast.success(t('languages.saveSuccess'))`. Drop save-success state.

### T-1.16 [P] — components/profile/SlugSettingsSection.tsx · S
- Line 177 ONLY. Slug-save success → `toast.success(...)`.
- **DO NOT TOUCH** lines 111 (warning), 117 (state info), 123 (credit warning), 184 (info), 190 (validation error — inline).

### T-1.17 [P] — components/settings/LinkedIdentitiesSection.tsx · S
- Lines 67, 72. Unlink success → `toast.success(...)`. Unlink error → `toast.error(...)`. Drop both states.

### T-1.18 [P] — components/settings/GrantedClientsSection.tsx · S
- Line 50. Revoke error → `toast.error(...)`. Drop `revokeError` state.

### T-1.19 [P] — components/exports/ExportProgressCard.tsx · S
- Lines 58, 69. Export-done success → `toast.success(...)`. Export error → `toast.error(...)`. Verify these are transient on-completion events (likely yes given the component name).

### T-1.20 [P] — components/exports/ExportFormDialog.tsx · S
- Line 163. Submit error → `toast.error(...)`. Verify dialog z-index doesn't hide the toast (notistack default z-index is 1400, MUI Dialog is 1300 — should be fine).

### T-1.21 [P] — components/exports/CoverLetterFormDialog.tsx · S
- Line 163. Submit error → `toast.error(...)`. Same z-index check as T-1.20.

### T-1.22 [P] — components/linkedin/PdfUploader.tsx · S
- Line 142. Upload error → `toast.error(...)`.

### T-1.23 [P] — components/linkedin/FileUploader.tsx · S
- Line 157. Upload error → `toast.error(...)`.

### T-1.24 [P] — components/linkedin/ProfileAnalyzer.tsx · S
- Line 49. Analyze error → `toast.error(...)`.

### T-1.25 [P] — components/chat/VisitorIdentificationDialog.tsx · S
- Line 78. Identify error → `toast.error(...)`. Same z-index check as T-1.20.

---

## Phase 2 — Cleanup (sequential, ~15 min)

### T-2.1 — Grep audit & dead-code removal · S
- Run `grep -rn "<Alert" frontend/src/pages frontend/src/components`. For each remaining match, confirm it appears in spec Section 7 NON-MIGRATIONS allow-list. If a match is NOT on the allow-list and was missed in Phase 1, add a new task (or migrate inline if trivial).
- Run `grep -rn "from '@mui/material'" frontend/src/pages frontend/src/components | grep "Alert"` and remove `Alert` from imports where no longer used in the file.
- Run `grep -rn "useState.*[Ss]uccess\|useState.*[Ee]rror" frontend/src/pages` and verify each remaining state is justified (load-error, persistent context, validation). Remove orphans.
- **Acceptance:** Every remaining `<Alert>` has a defensible reason; no orphan state hooks.

### T-2.2 — Lint & build · S
- `cd frontend && npm run lint && npm run build`. Fix any ESLint warnings introduced by the migration (unused imports, stale variables).
- **Acceptance:** Both commands exit 0.

---

## Phase 3 — Tests (parallel-safe with Phase 1 finishing, ~15 min)

### T-3.1 [P] — Unit test for useToast · S
- **File (new):** `frontend/src/hooks/__tests__/useToast.test.ts`
- Mock `notistack.useSnackbar`. Verify each variant calls `enqueueSnackbar` with the right options (variant, autoHideDuration override for error).
- ~40 LOC.

### T-3.2 [P] — E2E selector sweep · M
- Repo: `interview-me-test-prj`.
- Search: `grep -rn "data-testid.*alert\|data-testid.*error\|data-testid.*success" tests/`.
- For each test that targeted a now-migrated Alert, either:
  - Update the page-object/test to use `getByText` for the toast message; OR
  - Add `data-testid` to the toast call in the page (via `SnackbarProps`) to preserve the selector.
- Specific known-affected selectors: `login-error-alert`, `company-profile-backend-error`, `user-agent-name-error`. Others may surface during the sweep.
- Run `cd interview-me-test-prj && TEST_ENV=dev npx playwright test` after migration deploy and fix any red.

### T-3.3 [P] — Smoke test for toast infra · S
- **File:** `interview-me-test-prj/tests/smoke.spec.ts` (append a new test, do not refactor existing).
- Test: log in → navigate to company profile → click Save → expect a `notistack` snackbar visible bottom-right within 1s.

---

## Phase 4 — Deploy (sequential, ~15 min)

### T-4.1 — Version bump · S
- `interview-me-prj/gradle.properties`: `appVersion=1.45.1`
- `interview-me-prj/frontend/package.json`: `"version": "1.45.1"`

### T-4.2 — Build Docker image · S
- `cd interview-me-prj && bash buildImage.sh`
- **Acceptance:** image builds clean.

### T-4.3 — Deploy DEV · S
- `cd interview-me-prj/others/docker && docker compose up -d`
- Smoke test on `https://dev-apps.fhgomes.com/interviewme-app/`: log in, save company profile, see green toast bottom-right.

### T-4.4 — Commit + push · S
- Group commit: version bump + all migrated files + new hook + new tests.
- Commit message: `feat(ui): wave 33 — migrate action-feedback Alerts to notistack toasts`.

### T-4.5 — PROD deploy (REQUIRES FERNANDO APPROVAL) · S
- After Fernando confirms DEV smoke is good and approves PROD:
- `cd interview-me-prj && docker compose up -d`
- Smoke on `https://apps.fhgomes.com/interviewme-app/`.

---

## Task summary

| Phase | Count | Parallel-safe | Wall-clock |
|---|---|---|---|
| 0 — Infra | 4 | mostly sequential | 25 min |
| 1 — Migrations | 25 | yes (one file each) | 75 min |
| 2 — Cleanup | 2 | sequential | 15 min |
| 3 — Tests | 3 | yes | 15 min |
| 4 — Deploy | 5 | sequential | 15 min |
| **Total** | **39 tasks** | | **~2.5 h single / ~1.5 h two-agent** |

## Dependency graph (high-level)

```
T-0.1 ──► T-0.2 ──┐
              ├──► [Phase 1: T-1.1 .. T-1.25 in parallel]
T-0.3 ────────┤            │
T-0.4 ────────┘            ▼
                      T-2.1 ──► T-2.2 ──► T-4.1 ──► T-4.2 ──► T-4.3 ──► T-4.4 ──► T-4.5
                      
                      T-3.1, T-3.2, T-3.3 run anytime after their counterpart Phase 1 task lands
```
