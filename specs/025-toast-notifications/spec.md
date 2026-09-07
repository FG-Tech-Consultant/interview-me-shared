# Spec 025 — Toast Notifications (notistack migration)

**Wave:** 33
**Status:** Draft
**Created:** 2026-05-06
**Source:** Fernando deploy-test feedback (Wave 27, CompanyProfilePage save):
> "qdo eu do save changes no profile do company, a msg de sucesso ta la em cima escondida, prefiro aquelas floating msgs de erro e sucesso bonitinhas sabe qdo clica em botões, faz ações assim"

---

## 1. Design Notes

### Library choice — notistack
- **notistack ^3.x** wraps MUI `<Snackbar>` natively; supports stacking, named variants (`success` / `error` / `warning` / `info`), action buttons, persistent toasts, and dismiss on click. ~5 KB gzipped, MIT, TypeScript-native, exposes `useSnackbar` hook. Aligns with our existing MUI v5 design system — same tokens, same theming.
- **react-hot-toast** — different visual language, doesn't pick up MUI theme; rejected.
- **sonner** — beautiful, but Tailwind-first and bypasses MUI theming; rejected.
- **Custom build** — 5 KB savings not worth the maintenance + a11y surface (notistack handles `aria-live` and focus management).

### useToast hook ergonomics
Wrap notistack's `useSnackbar` in a typed hook in `frontend/src/hooks/useToast.ts`:
```typescript
export function useToast() {
  const { enqueueSnackbar } = useSnackbar();
  return {
    success: (msg: string, opts?: OptionsObject) =>
      enqueueSnackbar(msg, { variant: 'success', ...opts }),
    error: (msg: string, opts?: OptionsObject) =>
      enqueueSnackbar(msg, { variant: 'error', autoHideDuration: 6000, ...opts }),
    warning: (msg: string, opts?: OptionsObject) =>
      enqueueSnackbar(msg, { variant: 'warning', ...opts }),
    info: (msg: string, opts?: OptionsObject) =>
      enqueueSnackbar(msg, { variant: 'info', ...opts }),
  };
}
```
Default position: **bottom-right**. Auto-hide: 4s success / 6s error / 5s warning,info. `maxSnack: 3`.

### Migration strategy (3 phases)
- **Phase A — Infra:** add notistack dep, mount `<SnackbarProvider>` in `App.tsx` (above `<BrowserRouter>`), create `useToast` hook, add base i18n keys.
- **Phase B — Page migrations:** one task per surface; replace `useState<string|null>` + `<Alert severity="success|error">` for action feedback with `toast.success/error(...)`. Each surface ~5-10 LOC delta.
- **Phase C — Cleanup:** grep audit, drop dead state, drop unused `Alert` imports.

### What NOT to migrate (preserve as `<Alert>`)
- **Permanent banners:** suspended account, byok-failed-banner, "secret shown once" affordances.
- **Inline form validation:** field-level errors stay near the field (MUI `helperText`/`error` props).
- **Critical confirmations:** delete-job, revoke-client → modal `<Dialog>`, not toast.
- **Full-page error states:** ProfileEditorPage 35-40, route-level `<ErrorBoundary>`.
- **Empty states / info hints:** `<Alert severity="info">` that explains "no data yet" or product hints.

### Buzz angle
- Snappy product feel — every save/publish/copy gives instant floating confirmation.
- No more top-of-page Alert pushing content down (especially painful on long forms — the trigger for this wave).
- Stacking handles burst actions gracefully.
- Color-coded variants (green/red) scannable in <200 ms.

---

## 2. Overview

**Problem.** Action-feedback in the app today uses static `<Alert>` banners rendered at the top of pages, controlled by `useState<string | null>`. On long forms (CompanyProfilePage, SettingsPage, JobPostingFormPage) the user clicks Save at the bottom of a scrolled viewport — the success banner renders 2000 px above and is never seen. Confidence drops; users click Save again; double-submits and confusion follow.

**Solution.** Adopt **notistack** as the universal action-feedback layer. Replace state-based Alerts that signal *transient* action results with toasts at bottom-right. Keep `<Alert>` for *persistent* informational banners, inline form validation, and one-time-secret affordances.

**Audit (today).** 87 `<Alert>` occurrences total across `pages/` (54) + `components/` (33). Of those, ~25-30 are transient action-feedback patterns that should migrate; the rest stay (info hints, persistent banners, validation, empty states).

---

## 3. Constitution Compliance

- **Principle 1 (Simplicity).** One library, one hook, one provider. No bespoke notification system.
- **Principle 9 (Modularity, max 300 LOC per React component).** `useToast` centralizes the variant routing and i18n wiring — pages drop ~10 LOC each (state + Alert JSX), net negative LOC across the migration. No component grows.
- **Principle 14 (i18n parity en + pt-BR).** All new toast strings live behind `t('common.*')` keys with both locales.
- **No backend changes** — frontend-only feature. No DB migration, no API contract change.

---

## 4. Personas affected

- **Professional** (saves profile, publishes resume, exports, switches LinkedIn modes)
- **Company Admin** (saves company profile — the trigger feedback, publishes/edits jobs)
- **Recruiter** (revokes leads, contacts candidates) — visible feedback
- **Visitor** — no change (visitor pages use no transient action toasts)
- **Platform Admin** (test email send result on AdminPage)

---

## 5. User stories

1. **As a Company Admin saving the company profile**, I see a green floating toast "Profile updated" at bottom-right within 200 ms of the Save button reply, regardless of scroll position.
2. **As a Company Admin with a save failure** (validation, network, 500), I see a red toast that auto-hides in 6 s with the actual error message — long enough to read.
3. **As a user firing several actions quickly** (e.g. publish three skills back-to-back), each action's toast stacks visibly (max 3 on screen), oldest dismisses first.
4. **As a screen-reader user**, every toast is announced via `aria-live="polite"` (success/info) or `aria-live="assertive"` (error) — handled by notistack defaults.
5. **As a developer** adding a new action surface, I import `useToast` and write `toast.success(t('common.saved'))` in 2 lines — no boilerplate state, no Alert JSX.
6. **As Fernando reviewing the deploy**, the CompanyProfilePage save now shows the floating toast he asked for — no more buried banner.
7. **As a user copying the OAuth client secret** (ApiClientsPage) one-time, the secret stays visible in its `<Alert>` until I click "I've copied it" — that's preserved, not toast-ified.

---

## 6. Acceptance criteria

- **AC-1.** `notistack ^3.x` is added to `frontend/package.json` `dependencies`. No peer-dep warnings against `@mui/material@^5.15`.
- **AC-2.** `App.tsx` wraps the route tree with `<SnackbarProvider maxSnack={3} anchorOrigin={{ vertical: 'bottom', horizontal: 'right' }} autoHideDuration={4000}>`. Provider mounts inside `<ThemeProvider>` so toasts inherit MUI theme.
- **AC-3.** `frontend/src/hooks/useToast.ts` exists and exports a `useToast()` hook returning `{ success, error, warning, info }` typed functions. Error variant defaults to `autoHideDuration: 6000`.
- **AC-4.** `CompanyProfilePage.tsx` save success no longer renders the inline `<Alert severity="success">`; instead calls `toast.success(t('common.saved'))`. The `success` state and 3-second timeout are removed.
- **AC-5.** `CompanyProfilePage.tsx` save failure no longer renders inline `<Alert severity="error">`; calls `toast.error(...)` with the backend error message. The `backendError` state is removed (or kept only for the *separate* persistent layout-error path if any — verify per file).
- **AC-6.** `SettingsPage.tsx` migrates 3 action-feedback Alert pairs to toasts: (a) user-agent-name save success/error; (b) AI provider save success/error; (c) BYOK save success/error. The persistent BYOK-failed-banner (`data-testid="byok-failed-banner"`) STAYS as `<Alert>`.
- **AC-7.** Login/Register/CompanyRegister pages: action-feedback Alerts (errors after submit) migrate to toasts; persistent context Alerts (e.g. "session expired" banner on LoginPage line 154) stay as `<Alert>`.
- **AC-8.** Job CRUD: `JobPostingFormPage.tsx` save success/error → toast; AI-generation failure → toast. List-load error stays as `<Alert>`.
- **AC-9.** Profile / Skills CRUD action-feedback (`ProfileForm.tsx` line 109, `LanguageList.tsx` line 110) migrate to toasts; load-failure Alerts stay.
- **AC-10.** Settings sub-components: `LinkedIdentitiesSection.tsx` unlink success/error → toast; `GrantedClientsSection.tsx` revoke error → toast; `SlugSettingsSection.tsx` slug-save success → toast (validation/credit-warning Alerts stay).
- **AC-11.** AdminPage test-email result Alert (line 361) → toast.
- **AC-12.** `ApiClientsPage.tsx` "secret shown once" Alert (line 127) **STAYS** as `<Alert>` — explicitly out of migration scope (one-time-copy UX).
- **AC-13.** Inline form validation Alerts (e.g. EducationForm, JobExperienceForm field-error Alerts) **STAY** — those are existing field-error patterns that should arguably move to `helperText` but that is OUT OF SCOPE for this wave.
- **AC-14.** i18n parity: `common.saved`, `common.savingFailed`, `common.changesNotSaved`, `common.copied`, `common.copyFailed`, `common.deleted`, `common.actionFailed` exist in both `en` and `pt-BR` translation files.
- **AC-15.** Post-migration grep `grep -n "severity=\"success\"" frontend/src/pages frontend/src/components | wc -l` returns at most the count of explicitly-allow-listed persistent-success Alerts (LinkedInImportPage 526 import-success summary, SlugSettingsSection 117/177 slug-state info — to be confirmed during implementation; documented in `tasks.md`).

---

## 7. Surface area

### Dependency
- Add `notistack: "^3.0.1"` to `frontend/package.json` `dependencies`. Run `npm install` so `package-lock.json` updates.

### New files
- `frontend/src/hooks/useToast.ts` (~30 LOC)

### Modified files (Phase A — infra)
- `frontend/src/App.tsx` — wrap with `<SnackbarProvider>` inside `<ThemeProvider>`, above `<BrowserRouter>`. ~3 LOC added.
- `frontend/src/i18n/en.json` (or wherever common keys live) — add 7 keys.
- `frontend/src/i18n/pt-BR.json` — add 7 keys.

### Modified files (Phase B — migrations)

**Pages (concrete grep targets):**
1. `frontend/src/pages/CompanyProfilePage.tsx` (lines 170-171) — save success + backend error.
2. `frontend/src/pages/SettingsPage.tsx` (lines 393, 398, 526, 532, 662, 668) — agent name, AI provider, BYOK save feedback. **KEEP** lines 564 (byok-failed-banner) + 652 (BYOK info) + 726 (form-error Alert).
3. `frontend/src/pages/LoginPage.tsx` (line 147) — login error → toast. **KEEP** line 154 (session-context banner).
4. `frontend/src/pages/RegisterPage.tsx` (line 97) — register error → toast.
5. `frontend/src/pages/CompanyRegisterPage.tsx` (line 84) — company-register error → toast.
6. `frontend/src/pages/JobPostingFormPage.tsx` (line 157) — save / AI-gen error → toast. Drop `error` state.
7. `frontend/src/pages/AdminPage.tsx` (line 361) — test-email result → toast. **KEEP** lines 227, 320, 405 (load-error / empty-state).
8. `frontend/src/pages/LinkedInAnalyzerPage.tsx` (line 190) — analyze error → toast.
9. `frontend/src/pages/VisitorsPage.tsx` (line 246) — reveal error → toast. **KEEP** lines 119, 154 (load-error / empty).
10. `frontend/src/pages/CompanyLeadsPage.tsx` (line 258) — drawer status error → toast. **KEEP** lines 111, 360 (load-error / persistent transcript-warning).
11. `frontend/src/pages/ExportsPage.tsx` (line 121) — export error → toast.
12. `frontend/src/pages/LinkedInInboxPage.tsx` (line 158) — send-message error → toast.
13. `frontend/src/pages/oauth2/ConsentPage.tsx` (line 101) — consent error → toast.

**Components (concrete grep targets):**
14. `frontend/src/components/profile/ProfileForm.tsx` (lines 109, 113) — save success + error → toast.
15. `frontend/src/components/profile/LanguageList.tsx` (line 110) — save success → toast.
16. `frontend/src/components/profile/SlugSettingsSection.tsx` (line 177) — slug save success → toast. **KEEP** 111, 117 (state info), 123 (credit warning), 184, 190 (info / validation).
17. `frontend/src/components/settings/LinkedIdentitiesSection.tsx` (lines 67, 72) — unlink success + error → toast.
18. `frontend/src/components/settings/GrantedClientsSection.tsx` (line 50) — revoke error → toast.
19. `frontend/src/components/exports/ExportProgressCard.tsx` (lines 58, 69) — export-done success + error → toast.
20. `frontend/src/components/exports/ExportFormDialog.tsx` (line 163) — submit error → toast.
21. `frontend/src/components/exports/CoverLetterFormDialog.tsx` (line 163) — submit error → toast.
22. `frontend/src/components/linkedin/PdfUploader.tsx` (line 142) — upload error → toast.
23. `frontend/src/components/linkedin/FileUploader.tsx` (line 157) — upload error → toast.
24. `frontend/src/components/linkedin/ProfileAnalyzer.tsx` (line 49) — analyze error → toast.
25. `frontend/src/components/chat/VisitorIdentificationDialog.tsx` (line 78) — identify error → toast.

**Explicit NON-MIGRATIONS (DO NOT TOUCH):**
- `frontend/src/pages/ApiClientsPage.tsx` line 127 — secret-shown-once banner (one-time copy affordance, must stay visible until acknowledged).
- `frontend/src/pages/ApiClientsPage.tsx` lines 206, 225 — scope-restricted banner + create-error (the create-error is debatable; lean: keep as Alert because it stays inline in the form).
- `frontend/src/pages/PublicJobPage.tsx` line 161, `frontend/src/pages/LinkedInImportPage.tsx` 183/189/203/253/353/472/526/533/560/756 — these are state-context banners (matching info, mode-warnings, summary) inherent to the page; not transient feedback.
- `frontend/src/components/profile/JobExperienceList.tsx`, `EducationList.tsx`, `EducationForm.tsx`, `LanguageForm.tsx`, `JobExperienceForm.tsx`, `experience/ProjectList.tsx`, `experience/StoryList.tsx` — load-error / inline-validation Alerts.
- `frontend/src/components/profile/ProfileForm.tsx` line 113 (error) — VERIFY in implementation: if it's submit-error → migrate (covered by AC-9); if it's load-error → keep. Implementer should read context.
- `frontend/src/components/public-profile/RecruiterContactDialog.tsx`, `public-job/LeaveContactDialog.tsx`, `public-job/JobFitFromProfileBanner.tsx`, `billing/CoinConfirmationDialog.tsx` — dialog-internal feedback; lean keep (dialogs are already focused UX); migrate only if implementer confirms toast position is reachable from dialog z-index.

### i18n keys (en + pt-BR)
| Key | en | pt-BR |
|---|---|---|
| `common.saved` | Saved successfully | Alterações salvas |
| `common.savingFailed` | Could not save changes | Não foi possível salvar |
| `common.changesNotSaved` | Changes not saved | Alterações não salvas |
| `common.copied` | Copied to clipboard | Copiado |
| `common.copyFailed` | Could not copy | Não foi possível copiar |
| `common.deleted` | Deleted | Removido |
| `common.actionFailed` | Action failed | A ação falhou |

### E2E impact
Existing E2E selectors that locate `<Alert>` banners by text will mostly still work — the toast renders the same string, just inside notistack's snackbar container. Selectors using `data-testid` on the old Alert (e.g. `company-profile-backend-error`, `login-error-alert`) will need updates: either add the same `data-testid` to the toast call (notistack supports `SnackbarProps`) or update the test to use `getByText`. Tracked in `tasks.md` Phase 3.

---

## 8. Success metrics

- **Visibility:** 0 user reports of "didn't see the success message" within 14 days post-deploy.
- **Re-submit rate:** double-Save on CompanyProfilePage drops by ≥50% (measure via backend save-endpoint hit timing — two saves <2s apart from same user).
- **Code health:** net LOC delta across migrated files is **negative** — fewer state hooks, fewer JSX nodes, fewer timeouts.
- **Grep parity:** `grep -rn "<Alert severity=\"success\"\|severity=\"error\"" frontend/src/pages` post-migration matches the documented allow-list (no new transient feedback Alerts sneak in via PR).

---

## 9. Out of scope

- Migrating inline form-validation Alerts to MUI `helperText` — separate cleanup wave.
- Adding "Undo" buttons to destructive-action toasts — Wave 34+.
- Toast on form cancel/discard — silent (no toast).
- Mobile-specific positioning tweaks (bottom-center) — defer; bottom-right works on phones too.
- Backend-driven toasts (e.g. websocket "you have a new lead") — separate spec.
- Custom toast variants (e.g. branded colors per tenant) — Wave 35+.
- Animation customization beyond notistack's slide-in default.

---

## 10. Open questions for Fernando

1. **Position:** bottom-right (lean YES) vs bottom-center? Bottom-right is Material Design's recommendation and avoids covering the page's primary CTA on mobile. **Lean: bottom-right.**
2. **Auto-hide duration:** 4s success / 6s error sufficient? **Lean: yes.** Persistent toasts only for forms with unsaved-changes follow-up (none in this wave's scope).
3. **Undo affordance** on destructive-action toasts (delete job, revoke client)? **Lean: NO in v1** — destructive actions still go through a confirm `<Dialog>`, which is enough.
4. **Animation style:** notistack default slide-in vs custom fade? **Lean: default slide-in** — consistent with MUI Snackbar.
5. **Toast on cancel/discard** of form changes? **Lean: NO** — silent. Cancel is a non-event for the user.

---

## 11. Risks

- **R-1 — Multi-step wizards firing double toasts.** Some pages (LinkedInImportPage) have nested success states. Migration must audit each `useState` block to avoid `toast.success` firing N times for one user action. **Mitigation:** per-page review; the implementer must trace every `setSuccess(true)` call site, not just replace the JSX.
- **R-2 — ApiClientsPage secret-shown misclassification.** If this Alert gets migrated to a toast, the OAuth client secret will auto-hide in 4s and the user loses access forever (secret is shown once, never queryable again). **Mitigation:** explicitly listed in NON-MIGRATIONS (Section 7) and AC-12.
- **R-3 — E2E test breakage.** Tests that target `data-testid="login-error-alert"` etc. will fail after migration. **Mitigation:** Phase 3 task adds `data-testid` to toast calls (notistack supports passing `SnackbarProps` via the `enqueueSnackbar` options) OR updates the tests to `getByText`. Both are valid; prefer adding `data-testid` to the toast for selector stability.
- **R-4 — Persistent Alerts misclassified as transient.** Risk of migrating context banners (session-expired, byok-failed) that should NOT be transient. **Mitigation:** explicit allow-list in Section 7; AC-6/AC-7 call them out.
- **R-5 — `SnackbarProvider` placement.** If mounted *outside* `<ThemeProvider>`, toasts render with default MUI theme (wrong primary color). **Mitigation:** AC-2 nails the placement (inside `<ThemeProvider>`, above `<BrowserRouter>`).

---

## 12. Roadmap fit

Wave 33. Slots between Wave 32 (salary benchmark spec) and Wave 34 (TBD). Small scope (~2-3 h single agent, ~1 h with 2 parallel agents on page migrations). No backend changes — safe to ship hot on top of v1.45.0 with a PATCH bump (frontend-only UX polish).
