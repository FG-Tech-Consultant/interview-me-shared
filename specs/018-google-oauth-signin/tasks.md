# Tasks: Sign in / Sign up with Google

**Feature ID:** 018-google-oauth-signin
**Wave Target:** Wave 26
**Status:** Implementation complete (awaiting Google credentials → DEV deploy)
**Created:** 2026-05-06
**Last Updated:** 2026-05-06

## Implementation Status (2026-05-06, im-dev)

- ✓ Phase 0 (T-001..T-006): Liquibase migration `20260506034244-add-user-google-subject-id.xml`,
  master changelog wired, `spring-boot-starter-oauth2-client` added to backend + sboot,
  env vars wired into both compose files + `.env.example`, application.yml `spring.security.oauth2.client.registration.google` block + `server.forward-headers-strategy: framework`.
- ✓ Phase 1 (T-101..T-107): User schema + repository, `JwtIssuanceService` extracted (AuthService delegates), `GoogleOAuth2UserService` (5-branch resolution), success + failure handlers, SecurityConfig Order(0) chain, `IdentityLinkController` with GET + DELETE.
- ✓ Phase 2 (T-201..T-208): Google G logo SVG, i18n keys (en + pt-BR lockstep), `GoogleSignInButton` component, LoginPage + RegisterPage integration, `GoogleCallbackPage` bounce, App.tsx route, `identitiesApi`, `LinkedIdentitiesSection` in Settings.
- ✓ Phase 3 (T-301..T-306): unit tests for resolution logic, link controller, success/failure handlers — 19/19 PASS. E2E `auth/google-signin.spec.ts` + `auth/account-linking.spec.ts` written. Smoke spec extended.
- 🚧 Phase 4 (T-401..T-409): Version bumped to v1.44.0. Build + tsc verified. Docker build / deploy / commit DEFERRED — Fernando must provision Google OAuth2 client (T-401) and provide CLIENT_ID + CLIENT_SECRET before deploy.

---

## Task Status Legend

- `[ ]` Not Started
- `[P]` In Progress
- `[X]` Completed
- `[B]` Blocked
- `[S]` Skipped

## Task Format

```
### T-NNN [Phase X] {imperative title}
- Files: {paths}
- Depends on: {task IDs or none}
- Can parallel with: {task IDs}
- Estimate: {S/M/L} ({minutes})
- Acceptance: {1-line testable criterion}
```

**Sizes:** S = ≤15min, M = 15–30min, L = 30–60min (NEVER >60; decompose if larger).

---

## Parallelism Map (high level)

```
Phase 0 (T-001 → T-004) — strictly sequential foundation
        │
        ▼
Phase 1 (T-101 → T-107) — backend vertical slice; T-101 sequential, then T-102…T-107 parallelizable per file
        │
        ├──────────────────────────────────┐
        ▼                                  ▼
Phase 2 (T-201 → T-208) frontend       Phase 3 (T-301 → T-306) tests
   parallel within phase                   parallel within phase
        │                                  │
        └──────────────┬───────────────────┘
                       ▼
Phase 4 (T-401 → T-407) — strictly sequential deploy
```

---

## Phase 0 — Foundation (must run first, sequential)

### T-001 [Phase 0] Generate Liquibase migration for `users.google_subject_id`
- Files: `src/sboot/src/main/resources/db/changelog/{TIMESTAMP}-add-user-google-subject-id.xml` (NEW)
- Depends on: none
- Can parallel with: none (foundation)
- Estimate: M (20min)
- Acceptance: File exists with two changesets (add column + partial unique index, relax password_hash NOT NULL); both have `<rollback>`; XML validates against dbchangelog 4.20 XSD.

### T-002 [Phase 0] Register new migration in master changelog
- Files: `src/sboot/src/main/resources/db/changelog/db.changelog-master.yaml`
- Depends on: T-001
- Can parallel with: none
- Estimate: S (5min)
- Acceptance: New `- include: file: db/changelog/{TIMESTAMP}-add-user-google-subject-id.xml` line appended in chronological order. App boots without Liquibase errors against DEV PostgreSQL.

### T-003 [Phase 0] Add `spring-boot-starter-oauth2-client` dependency
- Files: `src/backend/build.gradle.kts` (or wherever Spring Boot starters live; verify whether `sboot/build.gradle.kts` is the right module — check existing `spring-boot-starter-oauth2-resource-server` location).
- Depends on: none
- Can parallel with: T-001, T-002 (different files)
- Estimate: S (10min)
- Acceptance: `./gradlew :backend:compileJava` (or `:sboot:compileJava`) succeeds. Dependency resolved.

### T-004 [Phase 0] Add `GOOGLE_OAUTH_CLIENT_ID` + `GOOGLE_OAUTH_CLIENT_SECRET` to env files
- Files: `src/.env.example` (create or update), `src/others/docker/compose.yaml` (DEV — add to `environment:` block of app service), `src/docker-compose.yml` (PROD — same).
- Depends on: none
- Can parallel with: T-001, T-002, T-003
- Estimate: S (10min)
- Acceptance: `.env.example` documents both vars (CLIENT_SECRET marked as secret). Compose files reference them via `${GOOGLE_OAUTH_CLIENT_ID}` / `${GOOGLE_OAUTH_CLIENT_SECRET}` in the app service. Actual `.env` values provisioned in T-401 (operational step).

### T-005 [Phase 0] Add Spring Security OAuth2 Client config to `application.yml`
- Files: `src/sboot/src/main/resources/application.yml` (or `application-dev.yml` / `application-prod.yml` — match existing convention).
- Depends on: T-003
- Can parallel with: T-006
- Estimate: S (10min)
- Acceptance: New block under `spring.security.oauth2.client.registration.google` with `client-id`, `client-secret` (env-referenced), `scope: openid,email,profile`, `redirect-uri: "{baseUrl}/login/oauth2/code/{registrationId}"`, `client-authentication-method: client_secret_post`. App boots; `actuator/configprops` reflects the registration.

### T-006 [Phase 0] Confirm `server.forward-headers-strategy: framework` in application.yml
- Files: `src/sboot/src/main/resources/application.yml`
- Depends on: none
- Can parallel with: T-001..T-005
- Estimate: S (5min)
- Acceptance: Setting present (add if missing). Required so Spring builds the redirect URI from `X-Forwarded-*` headers (subpath `/interviewme-app/`).

---

## Phase 1 — Backend vertical slice

### T-101 [Phase 1] Add `googleSubjectId` field to `User` and relax `passwordHash` to nullable
- Files: `src/backend/src/main/java/com/interviewme/model/User.java`
- Depends on: T-001 (column must exist in DB schema or test fails on boot)
- Can parallel with: none (other Phase 1 tasks compile against this)
- Estimate: S (10min)
- Acceptance: Field added with `@Column(name="google_subject_id", length=64)`. `passwordHash` annotation `nullable=false` removed. App still compiles.

### T-102 [Phase 1] Add `findByGoogleSubjectId` to `UserRepository`
- Files: `src/backend/src/main/java/com/interviewme/repository/UserRepository.java`
- Depends on: T-101
- Can parallel with: T-103, T-104, T-105
- Estimate: S (5min)
- Acceptance: Method `Optional<User> findByGoogleSubjectId(String googleSubjectId)` declared. Spring Data JPA generates the query at boot.

### T-103 [Phase 1] Implement `GoogleOidcUserService`
- Files: `src/backend/src/main/java/com/interviewme/auth/google/GoogleOidcUserService.java` (NEW)
- Depends on: T-101, T-102
- Can parallel with: T-104, T-105 (independent file)
- Estimate: L (45min)
- Acceptance: Extends `OidcUserService`. Override `loadUser(OidcUserRequest)` calls `super.loadUser`, then runs the 5-branch resolution logic (find-by-sub → auto-link → mismatch → fresh-create → reject-unverified). `@Transactional`. Logs structured outcome with sha256-truncated subject hash. Throws `OAuth2AuthenticationException` for rejected branches with distinct `OAuth2Error` codes (`email_not_verified`, `account_mismatch`).

### T-104 [Phase 1] Implement `GoogleAuthenticationSuccessHandler`
- Files: `src/backend/src/main/java/com/interviewme/auth/google/GoogleAuthenticationSuccessHandler.java` (NEW)
- Depends on: T-101 (needs User with tenantId/role)
- Can parallel with: T-103, T-105
- Estimate: M (25min)
- Acceptance: Extends `SimpleUrlAuthenticationSuccessHandler`. Reads OidcUser from authentication, looks up User row by sub, mints first-party JWT via existing `JwtService.generateToken(email, tenantId)`, redirects to `/auth/google/callback#token={jwt}&role={role}` (URL fragment, NOT query string). If `intent=link` was in state, redirects to `/settings?google_linked=true` instead.

### T-105 [Phase 1] Implement `GoogleAuthenticationFailureHandler`
- Files: `src/backend/src/main/java/com/interviewme/auth/google/GoogleAuthenticationFailureHandler.java` (NEW)
- Depends on: none (no DB)
- Can parallel with: T-103, T-104
- Estimate: S (15min)
- Acceptance: Maps OAuth2 error codes to query params: `email_not_verified` → `/login?google_error=email_not_verified`; `account_mismatch` → `/login?google_error=account_mismatch`; `access_denied` → `/login?google_error=cancelled`; default → `/login?google_error=internal`.

### T-106 [Phase 1] Add new `SecurityFilterChain` `@Order(0)` for OAuth2 Login
- Files: `src/sboot/src/main/java/com/interviewme/config/SecurityConfig.java`
- Depends on: T-103, T-104, T-105 (beans must exist for `.successHandler` / `.failureHandler` / `.userInfoEndpoint`)
- Can parallel with: T-107
- Estimate: M (30min)
- Acceptance: New `@Bean @Order(0) SecurityFilterChain googleLoginChain(HttpSecurity)` matches `/oauth2/authorization/**`, `/login/oauth2/code/**`, `/auth/google/callback`. `.oauth2Login(o -> o.userInfoEndpoint(u -> u.oidcUserService(googleOidcUserService)).successHandler(...).failureHandler(...))`. Stateful session policy on this chain. CSRF disabled. Existing Wave 21 chain bumped to `@Order(1)` if needed (it's already at 1; verify). Existing first-party chain stays at `@Order(2)`.

### T-107 [Phase 1] Implement `IdentityController` (GET + DELETE)
- Files:
  - `src/backend/src/main/java/com/interviewme/auth/google/IdentityController.java` (NEW)
  - `src/backend/src/main/java/com/interviewme/auth/google/dto/LinkedIdentityResponse.java` (NEW — Java record)
- Depends on: T-101, T-102
- Can parallel with: T-103, T-104, T-105, T-106
- Estimate: M (30min)
- Acceptance:
  - `GET /api/v1/me/identities` → 200 with array of one entry `{provider:"google", linked, subjectMasked, linkedAt}`. `@Transactional(readOnly=true)`.
  - `DELETE /api/v1/me/identities/google` → 204; 400 PASSWORD_REQUIRED if `passwordHash IS NULL`; 404 NOT_LINKED if `googleSubjectId IS NULL`. `@Transactional`. Tenant gate: lookup is current-auth-email-bound.
  - Errors as RFC 7807 `application/problem+json` (consistent with project convention).

---

## Phase 2 — Frontend vertical slice (can start when Phase 1 contracts are locked)

> Phase 2 + Phase 3 can run in parallel with each other after Phase 1 is complete.

### T-201 [Phase 2] Add Google G logo asset
- Files: `src/frontend/public/google-g.svg` (NEW)
- Depends on: none
- Can parallel with: T-202..T-208
- Estimate: S (5min)
- Acceptance: SVG of Google "G" logo committed (NOT fetched from Google CDN at runtime). Brand-compliant per https://developers.google.com/identity/branding-guidelines.

### T-202 [Phase 2] Add i18n keys to `auth.json` (en + pt-BR)
- Files: `src/frontend/src/locales/en/auth.json`, `src/frontend/src/locales/pt-BR/auth.json`
- Depends on: none
- Can parallel with: T-201, T-203..T-208
- Estimate: S (10min)
- Acceptance: Keys added per plan.md "i18n keys" section. Both files have identical key tree (no English fallback in pt-BR).

### T-203 [Phase 2] Add i18n keys to `settings.json` (en + pt-BR) for Linked Identities
- Files: `src/frontend/src/locales/en/settings.json`, `src/frontend/src/locales/pt-BR/settings.json`
- Depends on: none
- Can parallel with: T-201, T-202, T-204..T-208
- Estimate: S (10min)
- Acceptance: `linkedIdentities.title`, `linkedIdentities.google.{notLinked,linkedAs,linkButton,unlinkButton,unlinkBlockedNoPassword}` keys present in both locales.

### T-204 [Phase 2] Render "Continue with Google" button on `LoginPage`
- Files: `src/frontend/src/pages/LoginPage.tsx`
- Depends on: T-201, T-202
- Can parallel with: T-205..T-208
- Estimate: M (25min)
- Acceptance: Button rendered above email/password form with horizontal divider "OR" (i18n). `<a data-testid="login-google-button" href={`${import.meta.env.BASE_URL}oauth2/authorization/google`}>`. Brand-compliant styling. `?google_error=...` query param surfaces the appropriate i18n alert.

### T-205 [Phase 2] Render "Continue with Google" button on `RegisterPage`
- Files: `src/frontend/src/pages/RegisterPage.tsx`
- Depends on: T-201, T-202
- Can parallel with: T-204, T-206..T-208
- Estimate: M (20min)
- Acceptance: Same as T-204 with `data-testid="register-google-button"`.

### T-206 [Phase 2] Implement `GoogleCallbackPage` (bounce page)
- Files: `src/frontend/src/pages/GoogleCallbackPage.tsx` (NEW)
- Depends on: T-202
- Can parallel with: T-204, T-205, T-207, T-208
- Estimate: M (25min)
- Acceptance: Reads `window.location.hash`, parses `token` and `role`, persists token via existing auth store, navigates to `/dashboard` (USER) or `/company/dashboard` (COMPANY_ADMIN). Renders centered spinner with i18n "Signing you in...". `data-testid="google-callback-spinner"`. Handles missing/invalid fragment by redirecting to `/login?google_error=internal`.

### T-207 [Phase 2] Wire `/auth/google/callback` route in router
- Files: `src/frontend/src/App.tsx` (or `router.tsx`, whichever owns top-level routes)
- Depends on: T-206
- Can parallel with: T-204, T-205, T-208
- Estimate: S (5min)
- Acceptance: Route added OUTSIDE the authenticated layout (no auth guard). `<Route path="/auth/google/callback" element={<GoogleCallbackPage/>}/>`.

### T-208 [Phase 2] Add Linked Identities section to `SettingsPage`
- Files:
  - `src/frontend/src/pages/SettingsPage.tsx` (modify)
  - `src/frontend/src/api/auth.ts` (add `getLinkedIdentities`, `unlinkGoogle` helpers)
- Depends on: T-203, T-107 (API contract)
- Can parallel with: T-204, T-205, T-206, T-207
- Estimate: L (45min)
- Acceptance:
  - New collapsible "Linked Identities" section under Account tab.
  - One row for Google: shows status, "Link Google" anchor (href=`{BASE_URL}oauth2/authorization/google?intent=link`) when not linked; "Unlink" button (disabled with tooltip if no password set) when linked.
  - React Query key `['identities','me']`. Invalidates after unlink.
  - `data-testid="settings-link-google-button"`, `data-testid="settings-unlink-google-button"`, `data-testid="settings-linked-google-status"`.

---

## Phase 3 — Tests (parallel with Phase 2 once API contracts are locked)

### T-301 [Phase 3] Unit tests for `GoogleOidcUserService`
- Files: `src/backend/src/test/java/com/interviewme/auth/google/GoogleOidcUserServiceTest.java` (NEW)
- Depends on: T-103
- Can parallel with: T-302..T-306
- Estimate: L (45min)
- Acceptance: 6 tests — happyPath_freshUser_createsTenantAndUser, existingEmailUser_autoLinks, existingGoogleUser_returnsSameUser, googleSubMismatch_throws, emailNotVerified_throws, tenantNameDisambiguation_appliesSuffix. All green.

### T-302 [Phase 3] `@WebMvcTest` for `IdentityController`
- Files: `src/backend/src/test/java/com/interviewme/auth/google/IdentityControllerTest.java` (NEW)
- Depends on: T-107
- Can parallel with: T-301, T-303..T-306
- Estimate: M (30min)
- Acceptance: 5 tests — listIdentities_unauthenticated_returns401, listIdentities_returnsGoogleStatus, unlink_noPassword_returns400, unlink_notLinked_returns404, unlink_happyPath_returns204. All green.

### T-303 [Phase 3] Integration test for OAuth2 Login chain (mocked Google)
- Files: `src/backend/src/test/java/com/interviewme/auth/google/GoogleOAuth2LoginIntegrationTest.java` (NEW); WireMock fixtures under `src/backend/src/test/resources/wiremock/google/`
- Depends on: T-106 (chain wiring)
- Can parallel with: T-301, T-302, T-304..T-306
- Estimate: L (60min)
- Acceptance: `@SpringBootTest`. Mocks Google's authorization, token, and JWKS endpoints via WireMock. Triggers `/oauth2/authorization/google`, follows redirect through callback, asserts User row created, JWT redirect URL has `#token=` fragment.

### T-304 [Phase 3] E2E `tests/auth/google-signin.spec.ts`
- Files: `e2e/src/tests/auth/google-signin.spec.ts` (NEW); `e2e/src/pages/GoogleAuthPage.ts` (NEW POM)
- Depends on: Phase 2 complete (frontend rendered)
- Can parallel with: T-301, T-302, T-303, T-305, T-306
- Estimate: L (60min)
- Acceptance: Playwright route mocking on `/oauth2/authorization/google` returns a fake redirect to `/login/oauth2/code/google?code=fake`; further mocking returns a successful JWT-bearing fragment redirect to `/auth/google/callback`. Test asserts user lands on `/dashboard` post-bounce. Run via `npm run test:auth -- --grep google` (or new script).

### T-305 [Phase 3] E2E `tests/auth/account-linking.spec.ts`
- Files: `e2e/src/tests/auth/account-linking.spec.ts` (NEW); `e2e/src/pages/SettingsPage.ts` (extend existing POM)
- Depends on: Phase 2 complete
- Can parallel with: T-301..T-304, T-306
- Estimate: L (45min)
- Acceptance: Logs in as email/password user via `loginViaAPI`, navigates to /settings, link button visible. Mocks Google flow, asserts state flips to "Linked as g***@gmail.com". Then clicks Unlink, asserts state flips back. Asserts Unlink button is disabled when password is unset.

### T-306 [Phase 3] Verify i18n parity script (or add minimal grep check)
- Files: `src/frontend/scripts/check-i18n-parity.ts` (verify exists; if missing, create a minimal Node script that loads en + pt-BR JSON and asserts identical key tree).
- Depends on: T-202, T-203
- Can parallel with: T-301..T-305
- Estimate: S (15min)
- Acceptance: Script exits 0 against current state. Add to `frontend/package.json` scripts as `check:i18n` if missing. Run in pre-deploy task T-403.

---

## Phase 4 — Deploy (strictly sequential after Phases 1–3 green)

### T-401 [Phase 4] Provision Google OAuth2 Client in Google Cloud Console
- Files: none (manual operational task — Fernando runs in Google Cloud Console)
- Depends on: none (can be done in parallel with Phase 0; included here for sequencing)
- Can parallel with: any
- Estimate: M (20min)
- Acceptance: OAuth2 Client ID + Secret created. Authorized redirect URIs include both DEV (`https://dev-apps.fhgomes.com/interviewme-app/login/oauth2/code/google`) and PROD (`https://apps.fhgomes.com/interviewme-app/login/oauth2/code/google`). OAuth consent screen filled (scopes: openid, email, profile). Values copied into DEV `.env` and PROD `.env` (gitignored).

### T-402 [Phase 4] Bump version in `gradle.properties` to 1.42.0
- Files: `src/gradle.properties`
- Depends on: all Phase 1–3 green
- Can parallel with: T-403 (different files)
- Estimate: S (3min)
- Acceptance: `appVersion=1.42.0`.

### T-403 [Phase 4] Bump version in `frontend/package.json` to 1.42.0
- Files: `src/frontend/package.json`
- Depends on: all Phase 1–3 green
- Can parallel with: T-402
- Estimate: S (3min)
- Acceptance: `"version": "1.42.0"`.

### T-404 [Phase 4] Build Docker image
- Files: none (build artifact)
- Depends on: T-402, T-403, T-401 (env values must exist for boot smoke)
- Can parallel with: none
- Estimate: M (20min, including build wallclock)
- Acceptance: `cd src && bash buildImage.sh` succeeds; `docker image ls | grep interview-me` shows tag `1.42.0` and `latest`.

### T-405 [Phase 4] Deploy to DEV + run smoke
- Files: none (deploy step)
- Depends on: T-404
- Can parallel with: none
- Estimate: M (20min)
- Acceptance:
  - `cd src/others/docker && docker compose up -d` succeeds.
  - `curl -sf https://dev-apps.fhgomes.com/interviewme-app/actuator/health` returns 200.
  - `curl -sI https://dev-apps.fhgomes.com/interviewme-app/oauth2/authorization/google` returns 302 with Location pointing at `accounts.google.com`.
  - E2E: `cd e2e && npm run test:smoke && npm run test:auth -- --grep google` all green.
  - Manual: Fernando opens https://dev-apps.fhgomes.com/interviewme-app/register, clicks "Continue with Google", completes the flow with a real Google account, lands on dashboard.

### T-406 [Phase 4] Commit and push
- Files: all modified + new files in this spec
- Depends on: T-405 green
- Can parallel with: none
- Estimate: S (10min)
- Acceptance: Commit message references "Wave 26 — Google OAuth2 sign-in (v1.42.0)". `.env` files NOT committed (verify via `git status`). Push to remote branch.

### T-407 [Phase 4] ⏸ STOP — Ask Fernando before PROD deploy
- Files: none (gate)
- Depends on: T-406
- Can parallel with: none
- Estimate: S (5min wait + decision)
- Acceptance: Explicit "yes deploy PROD" from Fernando in chat. Document soft-launch decision: button on /register only first, monitor 7 days, then add to /login in v1.42.1.

### T-408 [Phase 4] Deploy to PROD (after approval)
- Files: none (deploy step)
- Depends on: T-407 (Fernando approval)
- Can parallel with: none
- Estimate: M (15min)
- Acceptance:
  - PROD `.env` confirmed to have `GOOGLE_OAUTH_CLIENT_ID` + `GOOGLE_OAUTH_CLIENT_SECRET`.
  - `cd src && docker compose up -d` succeeds.
  - `curl -sf https://apps.fhgomes.com/interviewme-app/actuator/health` returns 200.
  - `curl -sI https://apps.fhgomes.com/interviewme-app/oauth2/authorization/google` returns 302 → accounts.google.com with the PROD redirect URI.
  - PROD smoke (Fernando logs in once via Google) → green.

### T-409 [Phase 4] Update `project-overview.md` and changelog
- Files: `src/.specify/memory/project-overview.md`
- Depends on: T-408 PROD live
- Can parallel with: none
- Estimate: S (15min)
- Acceptance: New "Wave 26 — Google OAuth2 sign-in (`v1.42.0`)" entry added to "Shipped marketplace surfaces" section. Document version bumped (v2.3.0 → v2.4.0). PROD version bumped in header (v1.41.x → v1.42.0).

---

## Progress Summary

**Phase distribution:**
- Phase 0 (Foundation): 6 tasks (T-001 → T-006)
- Phase 1 (Backend): 7 tasks (T-101 → T-107)
- Phase 2 (Frontend): 8 tasks (T-201 → T-208)
- Phase 3 (Tests): 6 tasks (T-301 → T-306)
- Phase 4 (Deploy): 9 tasks (T-401 → T-409)

**Total: 36 tasks.**

> Note: this exceeds the 25-task soft cap mentioned in the task-decomposer constitution. The wave is genuinely large because it spans foundation + backend + frontend + tests + multi-environment deploy. Splitting further would fragment a coherent feature. We accept the size; alternative would be to split deploy phase into a follow-up "operational" spec but that delays value with no net benefit.

**Parallelizable clusters:**
- Cluster A (Phase 0 parallel-safe): T-003, T-004, T-006 can run together; T-001 → T-002 sequential; T-005 depends on T-003.
- Cluster B (Phase 1 parallel-safe after T-101 + T-102): T-103, T-104, T-105, T-107 can run in 4 parallel implementer dispatches.
- Cluster C (Phase 2 parallel-safe): T-204, T-205, T-206 + T-207 (sequential), T-208 — up to 4 parallel implementer dispatches.
- Cluster D (Phase 3 parallel-safe): T-301..T-306 all independent — up to 6 parallel.

**Estimated total wall-clock for one focused implementer:**
- Phase 0: ~60min (10+5+10+10+10+5 with some parallelism saving 5min)
- Phase 1: ~3.5h sequential, ~1.5h with parallel dispatches (T-103/104/105/107 in parallel)
- Phase 2: ~2.5h sequential, ~1h with parallel
- Phase 3: ~4h sequential, ~1.5h with 6 parallel agents
- Phase 4: ~2h sequential (deploy is naturally sequential, plus the STOP gate)

**Total:** ~6h with full parallelism, ~12h purely sequential. Realistic estimate **~2 working days** of focused effort with 1–2 implementers.

---

## Notes / Operational

- `.env` files MUST NOT be committed. Verify with `git status` before T-406.
- Liquibase migration runs automatically on app boot; verify against DEV PostgreSQL container before tagging the image.
- After T-408 PROD live, watch logs for 24h: `docker logs -f interview-me-app | grep "Google sign-in"`. Look for unexpected `outcome=rejected_*` patterns.
- Wave 24 (BYOK) is in flight by another agent — coordinate merge order if both branches touch `SecurityConfig.java`. (Wave 24 should NOT touch SecurityConfig per its scope, but verify.)

---

**Last Updated:** 2026-05-06
**Next Review:** after T-405 DEV smoke
