# Implementation Plan: Sign in / Sign up with Google

**Feature ID:** 018-google-oauth-signin
**Wave Target:** Wave 26
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0

---

## Reference

- Spec: `/var/opt/workspaces/interviewme/src/specs/018-google-oauth-signin/spec.md`
- Constitution: `/var/opt/workspaces/interviewme/src/.specify/memory/constitution.md` (v2.4.0) — Principles 1, 4, 6, 7, 11.
- Tech context: `/var/opt/workspaces/interviewme/src/.specify/memory/tech-context.md`
- Companion (DO NOT confuse): `/var/opt/workspaces/interviewme/src/specs/015-public-apis-oauth2/spec.md` — Wave 21, the *outbound* OAuth2 we ship to ATS integrations. This Wave 26 plan is *inbound* OAuth2.
- ADRs: none new for this wave (see "ADR Required?" below).

---

## Executive Summary

We ship Google sign-in/sign-up by adding **Spring Security OAuth2 Client** (the Relying Party / OIDC Client starter) on a NEW dedicated `SecurityFilterChain` (Order 0, ahead of the Wave 21 chain). The frontend renders a "Continue with Google" anchor that navigates to `/oauth2/authorization/google` — Spring handles state/PKCE, the redirect to Google, the callback, and ID token validation against Google's JWKS.

A custom `GoogleOidcUserService` extends Spring's stock `OidcUserService` to resolve the Google identity claims to a User row using a 5-branch decision (find-by-sub → auto-link-by-email → reject-mismatch → fresh-create → reject-unverified). On success, a `GoogleAuthenticationSuccessHandler` mints our existing first-party HMAC JWT (via the existing `JwtService.generateToken`) and redirects to a frontend bounce page (`/auth/google/callback`) that reads the JWT from the URL fragment, stores it, and routes to the role-appropriate dashboard.

User schema gets one new column (`google_subject_id` with partial-unique index) and one nullable relaxation (`password_hash`), via a single timestamped Liquibase changeset.

**Key Deliverables:**
- New backend package `com.interviewme.auth.google` (4 classes, ~250 LOC total).
- One Liquibase migration.
- New SecurityFilterChain (Order 0).
- Two frontend additions: button on Login/Register pages; Linked Identities section in Settings; new `/auth/google/callback` bounce page.
- One backend identity-management controller (3 endpoints).
- E2E tests (Playwright route mocking) + integration tests.

**Timeline:** ~2–3 days of focused work for one im-implementer (S/M tasks dominate).
**Complexity:** **Medium** — cookbook usage of Spring Security OAuth2 Client; care needed around chain precedence vs Wave 21.

---

## Constitution Check

**Principle 1 — Simplicity First:** PASSED. We use Spring Security stock support; no custom Google SDK, no custom HTTP client, no JS Google SDK. Frontend button is a plain `<a>`. Single new package on backend.

**Principle 2 — Containerization:** PASSED. New env vars (`GOOGLE_OAUTH_CLIENT_ID`, `GOOGLE_OAUTH_CLIENT_SECRET`) wired into Docker Compose (DEV `others/docker/compose.yaml` + PROD `docker-compose.yml`) with `.env` references. No new container. No new volumes.

**Principle 3 — Modern Java:** PASSED. Records for DTOs (`LinkedIdentityResponse`). No virtual-thread changes (none needed; OIDC callback is request-bound).

**Principle 4 — Multi-Tenant Isolation:** PASSED. Google signup creates a fresh tenant; cross-tenant reuse impossible by construction (`google_subject_id` globally UNIQUE).

**Principle 5 — AI / LLM:** N/A.

**Principle 6 — Observability:** PASSED. Structured logs at every decision branch. Sha256 truncated subject hash, never raw `sub`.

**Principle 7 — Security:** PASSED. `email_verified=true` enforced. CLIENT_SECRET in env only. JWT delivered via URL fragment (not query). Stock JWKS validation. No Google access/refresh tokens persisted.

**Principle 8 — Multi-Tenant (architecture-level):** PASSED. New User → new Tenant; existing tenant filter mechanism unchanged.

**Principle 9 — Freemium:** N/A — sign-in is free.

**Principle 10 — Modularity:** PASSED. New package `auth.google` is its own cohesive module; `GoogleOidcUserService` <120 LOC; `GoogleAuthenticationSuccessHandler` <80 LOC.

**Principle 11 — Liquibase:** PASSED. Single timestamped changeset, includes rollback.

**Principle 12 — Async Jobs:** N/A — sign-in is synchronous request flow.

**Principle 13 — LinkedIn Compliance:** N/A.

**Principle 14 — Event-Driven:** Optional — we may publish a `GoogleSignInEvent(tenantId, userId, outcome, at)` for future audit dashboard. Not required for v1; deferred. Marked in Risks.

**Overall: PASSED.** No exceptions.

---

## Approach

### Why Spring Security OAuth2 Client (not custom)

- Spring Boot 4.x / Spring Security 6.4 has first-class OIDC RP support: state, PKCE, JWKS caching, ID token validation are all built in.
- `provider: google` is a Spring Boot built-in alias — we don't need to declare authorization-uri / token-uri / jwk-set-uri.
- Custom code is limited to: (1) extending `OidcUserService` for our user-resolution logic, (2) a `SimpleUrlAuthenticationSuccessHandler` to mint our JWT, (3) one controller for link/unlink, (4) one extra `SecurityFilterChain` bean.

### Why a separate `SecurityFilterChain` (Order 0)

- Wave 21 already owns `/oauth2/**` on its public-API chain. Our flow needs `/oauth2/authorization/**` (Spring's default base for initiating an OIDC flow) and `/login/oauth2/code/**` (Spring's default callback). These ARE under `/oauth2/...` so they would match the Wave 21 chain first.
- Solution: a NEW chain at `@Order(0)` that exclusively matches `/oauth2/authorization/**`, `/login/oauth2/code/**`, and `/auth/google/callback` (the frontend bounce page is served as a static SPA route, but we want the callback URL itself reserved on the OAuth2 Login chain).
- Wave 21 chain (currently `@Order(1)`) keeps owning `/oauth2/token`, `/oauth2/jwks`, `/.well-known/**`, `/api/public/v1/**`.
- First-party JWT chain stays at `@Order(2)`.

### Why column-on-User (not `user_identity` table) for v1

- Only one IdP in v1 (Google). Adding a 6th column is cheaper than a new table + join.
- When we add Microsoft / GitHub (separate future spec), we extract to `user_identity (user_id, provider, provider_subject, email_at_link, linked_at, UNIQUE(provider, provider_subject))` via a non-destructive migration. Documented in spec Out of Scope #1.

### JWT delivery decision: URL fragment, not cookie, not JSON

| Option | Pro | Con |
|---|---|---|
| HTTP-only cookie set by callback | Simplest server-side | Frontend currently reads JWT from `localStorage` for axios — would need a coordinated frontend rewrite |
| JSON via XHR | API-clean | Doesn't fit the redirect-based OAuth2 callback model |
| URL fragment (`#token=...`) ON A FRONTEND BOUNCE PAGE | Matches existing localStorage pattern; fragment never sent to server logs | Slight client-side complexity (bounce page) |

We pick **URL fragment + bounce page** because it preserves the existing localStorage-based auth model with zero changes to axios interceptors / API clients.

---

## Module Map

### `backend/` — new package `com.interviewme.auth.google`

```
backend/src/main/java/com/interviewme/auth/google/
├── GoogleOidcUserService.java          (~120 LOC) — extends OidcUserService, resolves claims → User
├── GoogleAuthenticationSuccessHandler  (~80 LOC)  — mints first-party JWT, redirects to bounce page
├── GoogleAuthenticationFailureHandler  (~40 LOC)  — maps OAuth2/OIDC errors to /login?google_error=...
└── IdentityController.java             (~80 LOC)  — GET /me/identities, DELETE /me/identities/google
```

### `backend/` — modified existing files

- `model/User.java` — add `googleSubjectId` field (with `@Column(name="google_subject_id", length=64, unique=false)` — uniqueness enforced via partial index in DB), relax `passwordHash` to nullable in JPA mapping (`@Column(name="password_hash", nullable=true)`).
- `repository/UserRepository.java` — add `Optional<User> findByGoogleSubjectId(String subjectId)`.
- `service/AuthService.java` — extract `JwtIssuanceService` (or just call `jwtService.generateToken` directly from the success handler — simpler). **Decision: skip the extract; the success handler injects `JwtService` directly.** Lower risk, no AuthService changes.
- `service/TenantService` (if exists) — add `createTenantWithDisambiguation(name)` helper. If no service exists, inline the logic in `GoogleOidcUserService`.

### `sboot/` — modified

- `config/SecurityConfig.java` — new `@Bean @Order(0) SecurityFilterChain googleLoginChain(HttpSecurity)` that:
  - Matches `/oauth2/authorization/**`, `/login/oauth2/code/**`, `/auth/google/callback`.
  - `.oauth2Login(o -> o.userInfoEndpoint(u -> u.oidcUserService(googleOidcUserService)).successHandler(...).failureHandler(...))`.
  - Permits all (these paths are part of the OAuth handshake).
  - CSRF disabled on this chain (OAuth2 Login filter handles state).
  - Stateful session policy ON for THIS chain only — Spring's OAuth2 Login NEEDS a server-side session to store the request attributes between auth-request and callback. (This is a deliberate exception to the otherwise stateless policy. Session is short-lived and invalidated immediately after success.)
- `config/SecurityConfig.java` — bump existing chains' Orders if needed (Wave 21 stays at 1, first-party at 2).
- `application.yml` (or `application-dev.yml`/`application-prod.yml`):
  ```yaml
  spring:
    security:
      oauth2:
        client:
          registration:
            google:
              client-id: ${GOOGLE_OAUTH_CLIENT_ID}
              client-secret: ${GOOGLE_OAUTH_CLIENT_SECRET}
              scope: openid,email,profile
              redirect-uri: "{baseUrl}/login/oauth2/code/{registrationId}"
              client-authentication-method: client_secret_post
  ```
  Note: `{baseUrl}` is a Spring Security placeholder. With deployment behind nginx serving `/interviewme-app/`, we MUST set `server.forward-headers-strategy: framework` so Spring builds the redirect URI using the `X-Forwarded-*` headers nginx already sets — otherwise the redirect URI becomes the internal `http://app:8080/...` which Google rejects.
- New env vars — see Env Vars section below.

### `frontend/`

- `pages/LoginPage.tsx` — add Google button + horizontal divider above the existing form.
- `pages/RegisterPage.tsx` — same.
- `pages/SettingsPage.tsx` — add Linked Identities section (Account tab).
- `pages/GoogleCallbackPage.tsx` — NEW. Bounce page that reads `#token=...&role=...` from URL fragment, calls `useAuthStore` (or whatever exists today) to persist token, navigates.
- `App.tsx` / `router.tsx` — register `/auth/google/callback` route mapped to `GoogleCallbackPage`.
- `api/auth.ts` — add `getLinkedIdentities()` and `unlinkGoogle()` helpers (NO function for sign-in/link-init: those are pure browser navigations to `/oauth2/authorization/google`).
- `locales/en/auth.json`, `locales/pt-BR/auth.json` — add keys (REQ-006).
- `locales/en/settings.json`, `locales/pt-BR/settings.json` — add `linkedIdentities.*` keys.
- `public/google-g.svg` — Google G logo (downloaded once, committed; not fetched from Google CDN).

### `e2e/` (if present in monorepo) or `interview-me-test-prj/`

- New Page Objects: `GoogleAuthPage` (mocked), `LinkedIdentitiesSection` POM.
- New tests: `tests/auth/google-signin.spec.ts`, `tests/auth/account-linking.spec.ts`.
- Reuse existing `loginViaAPI` helper for the link test (need to be authenticated first).
- Mock Google's authorization + token endpoints via `page.route(...)`.

---

## Data Model

### Liquibase Migration

**Filename:** `yyyyMMddHHmmss-add-user-google-subject-id.xml` (timestamp generated at task time, e.g. `20260506143000-add-user-google-subject-id.xml`).
**Path:** `src/sboot/src/main/resources/db/changelog/`.
**Master:** add include line in `src/sboot/src/main/resources/db/changelog/db.changelog-master.yaml`.

```xml
<?xml version="1.0" encoding="UTF-8"?>
<databaseChangeLog
    xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog
                        http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-4.20.xsd">

    <changeSet id="20260506143000-1" author="im-implementer">
        <comment>Wave 26: Add google_subject_id to users for Google OAuth2 sign-in.</comment>

        <addColumn tableName="users">
            <column name="google_subject_id" type="VARCHAR(64)">
                <constraints nullable="true"/>
            </column>
        </addColumn>

        <!-- Partial unique index — allows many NULLs, enforces uniqueness on non-NULL. -->
        <sql>
            CREATE UNIQUE INDEX idx_users_google_subject_id
                ON users (google_subject_id)
                WHERE google_subject_id IS NOT NULL;
        </sql>

        <rollback>
            <sql>DROP INDEX IF EXISTS idx_users_google_subject_id;</sql>
            <dropColumn tableName="users" columnName="google_subject_id"/>
        </rollback>
    </changeSet>

    <changeSet id="20260506143000-2" author="im-implementer">
        <comment>Wave 26: Relax users.password_hash to nullable for Google-only users.</comment>

        <dropNotNullConstraint tableName="users" columnName="password_hash"/>

        <rollback>
            <!-- Rollback only safe if no NULL rows exist; admin must verify. -->
            <addNotNullConstraint tableName="users" columnName="password_hash"/>
        </rollback>
    </changeSet>
</databaseChangeLog>
```

### JPA model change

`backend/src/main/java/com/interviewme/model/User.java`:
- Add `@Column(name = "google_subject_id", length = 64) private String googleSubjectId;`
- Change `@Column(name = "password_hash", nullable = false)` → `@Column(name = "password_hash") private String passwordHash;` (nullable defaults to true).

### Repository change

`backend/src/main/java/com/interviewme/repository/UserRepository.java`:
```java
Optional<User> findByGoogleSubjectId(String googleSubjectId);
```

---

## API Contracts

### Endpoints handled BY Spring Security (no controller code)

| Method | Path | Auth | Description |
|---|---|---|---|
| GET | `/oauth2/authorization/google` | None | Initiates OIDC flow. Spring redirects to Google's consent. |
| GET | `/oauth2/authorization/google?intent=link` | First-party JWT cookie/header | Same as above but the success handler treats the callback as a "link" instead of a "sign-in". `intent` is round-tripped via OAuth2 state parameter (Spring's `OAuth2AuthorizationRequestResolver` customization). |
| GET | `/login/oauth2/code/google` | None (handles state) | Spring's default callback. Spring exchanges code, validates ID token, calls `GoogleOidcUserService.loadUser`, then runs our success/failure handler. |

### New REST Endpoints (controlled by `IdentityController`)

#### `GET /api/v1/me/identities`

- **Auth:** First-party JWT (existing chain).
- **Request:** none.
- **Response 200:**
  ```json
  {
    "identities": [
      {
        "provider": "google",
        "linked": true,
        "subjectMasked": "g***@gmail.com",
        "linkedAt": "2026-05-06T14:23:11Z"
      }
    ]
  }
  ```
- **Errors:** 401 if not authenticated.
- **Tenant scope:** Reads from current authentication's email/tenantId — no parameter, no cross-tenant possible.

#### `DELETE /api/v1/me/identities/google`

- **Auth:** First-party JWT.
- **Request:** none.
- **Response 204:** on success.
- **Errors:**
  - 400 `PASSWORD_REQUIRED`: `password_hash IS NULL` — must set a password first.
  - 404 `NOT_LINKED`: `google_subject_id IS NULL`.
  - 401: not authenticated.

#### Frontend bounce page route

- `GET /auth/google/callback` — served by SPA. Not a backend endpoint. Reads `window.location.hash`, parses `token`/`role`, persists token, navigates.

### Error Format

Reuse RFC 7807 `application/problem+json` format (already in use across project).

---

## Security & Multi-Tenant Gate

**Verbatim quote from CLAUDE.md (workspace) — Spring/JPA Transaction Guidelines:**
> "Add `@Transactional(readOnly = true)` to all read/query methods... Add `@Transactional` to all methods that modify data..."

Applied:
- `GoogleOidcUserService.loadUser()` is invoked WITHIN Spring Security's filter, OUTSIDE of any controller — but the user-resolution method MUST be `@Transactional` (writes) since it can create Tenant + User rows.
- `IdentityController.unlinkGoogle()` → `@Transactional` on service method.
- `IdentityController.listIdentities()` → `@Transactional(readOnly = true)`.

**Defense in depth (per Constitution Principle 8 + Wave 21 pattern):**
- Wave 21 endpoints enforce both `@PreAuthorize("hasAuthority('SCOPE_xxx')")` AND `resource.tenantId == principal.tenantId()`. Wave 26 endpoints are simpler — they operate on `current authenticated user's own row` — but we still enforce:
  - Linking: success handler asserts the resolved User row has `tenantId == authenticatedUser.tenantId` before persisting (impossible to violate by construction since we look up by current auth, but the assert is cheap insurance).
  - Unlinking: service-layer assert `targetUser.tenantId == currentAuth.tenantId`. Cross-tenant impossible since current auth's email is the lookup key, but the assert is documented.

**Email verification gate:** `GoogleOidcUserService.loadUser()` checks `oidcUser.getEmailVerified() == Boolean.TRUE` before any User write. Throws `OAuth2AuthenticationException(new OAuth2Error("email_not_verified"))` if false → routed by `GoogleAuthenticationFailureHandler` to `/login?google_error=email_not_verified`.

**No `repository.findAll().stream().filter()` — flagged in Risks if discovered during impl.**

**No controller-level `@Transactional` + `try/catch RuntimeException` (Wave 21 cleanup pattern) — adhered to.**

---

## Frontend Wiring

### Routes added

`src/frontend/src/App.tsx` (or wherever the Router is):
```tsx
<Route path="/auth/google/callback" element={<GoogleCallbackPage />} />
```

The route is OUTSIDE the authenticated layout (no JWT required to render — the page itself sets the JWT).

### i18n keys

**`src/frontend/src/locales/en/auth.json`** (add):
```json
{
  "continueWithGoogle": "Continue with Google",
  "or": "OR",
  "googleErrorCancelled": "Sign-in cancelled. Try again or use email and password.",
  "googleErrorEmailNotVerified": "Your Google email is not verified. Verify it in your Google account and try again.",
  "googleErrorAccountMismatch": "This email is registered with a different Google account. Sign in with email/password and re-link in Settings.",
  "googleErrorInternal": "Something went wrong. Please try again."
}
```

**`src/frontend/src/locales/pt-BR/auth.json`** (add):
```json
{
  "continueWithGoogle": "Continuar com Google",
  "or": "OU",
  "googleErrorCancelled": "Login cancelado. Tente novamente ou use e-mail e senha.",
  "googleErrorEmailNotVerified": "Seu e-mail do Google não está verificado. Verifique-o na sua conta Google e tente novamente.",
  "googleErrorAccountMismatch": "Este e-mail está registrado com outra conta Google. Faça login com e-mail/senha e religue em Configurações.",
  "googleErrorInternal": "Algo deu errado. Por favor, tente novamente."
}
```

**`src/frontend/src/locales/{en,pt-BR}/settings.json`** (add `linkedIdentities` subtree):
```json
{
  "linkedIdentities": {
    "title": "Linked Identities",                              // pt: "Identidades vinculadas"
    "google": {
      "notLinked": "Not linked",                                // pt: "Não vinculado"
      "linkedAs": "Linked as {{email}}",                        // pt: "Vinculado como {{email}}"
      "linkButton": "Link Google",                              // pt: "Vincular Google"
      "unlinkButton": "Unlink",                                 // pt: "Desvincular"
      "unlinkBlockedNoPassword": "Set a password first to avoid lockout"  // pt: "Defina uma senha antes para evitar bloqueio"
    }
  }
}
```

### State management

- React Query key: `['identities', 'me']`. Invalidated after `unlinkGoogle` mutation.
- After Google sign-in callback: same `useAuthStore` (or whatever exists) that email/password login uses. The bounce page calls `setToken(...)` then `navigate(...)`.

### `data-testid` for E2E

- `<a data-testid="login-google-button" href={...}>` on LoginPage.
- `<a data-testid="register-google-button" href={...}>` on RegisterPage.
- `<a data-testid="settings-link-google-button" href={...}>` on SettingsPage.
- `<button data-testid="settings-unlink-google-button">` on SettingsPage.
- `<div data-testid="google-callback-spinner">` on GoogleCallbackPage.

---

## Test Strategy

### Unit (Java JUnit, `@SpringBootTest(webEnvironment = NONE)` or pure JUnit)

- `GoogleOidcUserServiceTest`:
  - happyPath_freshUser_createsTenantAndUser
  - existingEmailUser_autoLinks
  - existingGoogleUser_returnsSameUser
  - googleSubMismatch_throws409
  - emailNotVerified_throws401
  - tenantNameDisambiguation_appliesSuffix
- `IdentityControllerTest` (using `@WebMvcTest`):
  - listIdentities_unauthenticated_returns401
  - listIdentities_returnsGoogleStatus
  - unlink_noPassword_returns400
  - unlink_notLinked_returns404
  - unlink_happyPath_returns204

### Integration (`@SpringBootTest`, full Spring context)

- `GoogleOAuth2LoginIntegrationTest`:
  - Mock Google's JWKS + token endpoint via WireMock.
  - Trigger `/oauth2/authorization/google` → assert redirect to mock Google.
  - POST mock callback → assert User row persisted, JWT cookie/fragment present.
- Reuse `AbstractIntegrationTest` if it exists; otherwise extend Wave 21's pattern.

### E2E (Playwright, in `interview-me-test-prj/` or `e2e/` in monorepo)

- `tests/auth/google-signin.spec.ts`:
  - `page.route('**/oauth2/authorization/google', ...)` — intercept and redirect to fake Google.
  - `page.route('**/oauth2.googleapis.com/token', ...)` — return mocked token JSON.
  - `page.route('**/www.googleapis.com/oauth2/v3/certs', ...)` — return our test JWKS.
  - Or simpler: mock the FRONTEND-visible callback by hitting `/login/oauth2/code/google?code=fake&state=...` directly and asserting the bounce page parses the fragment correctly. (Spring Security needs a real flow for the integration test; for E2E we can shortcut to the bounce page.)
- `tests/auth/account-linking.spec.ts`:
  - Login as email/password user via `loginViaAPI` helper.
  - Navigate to /settings → click "Link Google".
  - Mock callback → assert `data-testid="settings-linked-google-status"` shows "Linked as g***@gmail.com".
  - Click "Unlink" → assert success → state flips to "Not linked".

### Manual smoke (one-time)

- Real Google account against DEV before PROD deploy. Cannot Playwright-mock the actual Google consent screen.

---

## Versioning Bump

- **MINOR:** v1.41.x → v1.42.0. New user-facing feature; no breaking changes.
- Both `gradle.properties` and `frontend/package.json` updated as a single atomic step in tasks.

---

## Deployment Plan

### Pre-deploy: provision Google OAuth2 client

This step is a manual one-time operation by Fernando in Google Cloud Console.

1. Create / use a Google Cloud project for InterviewMe.
2. APIs & Services → OAuth consent screen → External / Internal (Internal if Google Workspace, External otherwise) → fill app name, support email, scopes (`openid`, `email`, `profile`), domain authorization.
3. APIs & Services → Credentials → Create Credentials → OAuth client ID → Web application.
4. Authorized redirect URIs:
   - DEV: `https://dev-apps.fhgomes.com/interviewme-app/login/oauth2/code/google`
   - PROD: `https://apps.fhgomes.com/interviewme-app/login/oauth2/code/google`
5. Copy CLIENT_ID + CLIENT_SECRET → store in DEV `.env` and PROD `.env`.

### DEV deploy

1. Bump version: `gradle.properties` + `frontend/package.json` → `1.42.0`.
2. Build: `cd src && bash buildImage.sh`.
3. Deploy: `cd src/others/docker && docker compose up -d`.
4. Smoke E2E: `cd e2e && npm run test:auth -- --grep google` (or equivalent). Expect green.
5. Manual smoke: Fernando opens `https://dev-apps.fhgomes.com/interviewme-app/register`, clicks Continue with Google, completes flow with his real Google account, verifies tenant created.

### STOP — confirm DEV smoke before PROD

⏸ Ask Fernando explicitly. Do not deploy PROD without approval.

### PROD deploy

1. Ensure PROD `.env` has `GOOGLE_OAUTH_CLIENT_ID` + `GOOGLE_OAUTH_CLIENT_SECRET`.
2. `cd src && docker compose up -d`.
3. Verify `curl -sf https://apps.fhgomes.com/interviewme-app/actuator/health`.
4. Verify `https://apps.fhgomes.com/interviewme-app/oauth2/authorization/google` returns a 302 to `accounts.google.com`.
5. Soft-launch — initial release adds the button only to `/register`. Monitor for 7 days. If clean, add to `/login` in v1.42.1.

### Rollout polish (post-launch)

- Update `.specify/memory/project-overview.md` with Wave 26 entry.
- Add to changelog.
- Watch logs for `outcome=rejected_*` patterns; tune messages if confusing.

---

## ADR Required?

**No new ADR for v1.** This wave uses cookbook Spring Security OAuth2 Client. No novel decisions.

**Future ADR triggered when:** we add a 2nd federated IdP (Microsoft / GitHub / LinkedIn). At that point: ADR-005 (or whatever next number) — "Federated identity layout: column-per-provider vs `user_identity` table". Lean answer in advance: extract to table at IdP #2.

---

## Risk Register

| # | Risk | Probability | Impact | Mitigation |
|---|------|-------------|--------|------------|
| R1 | CLIENT_SECRET committed by mistake | Low | High | `.env` gitignored; pre-commit hook scans for secrets; rotate via GCP Console + restart in case of leak. |
| R2 | Path collision with Wave 21 — `/oauth2/**` already registered | Medium | Medium | New chain at `@Order(0)` matches `/oauth2/authorization/**` and `/login/oauth2/code/**` ONLY. Wave 21 keeps `/oauth2/token` etc. Integration test must include "Wave 21 token cannot reach Wave 26 callback" assertion. |
| R3 | `server.forward-headers-strategy` missing → redirect URI mismatch with Google | Medium | High | Plan explicitly sets `framework`. Add a one-line check in deploy smoke: `curl -I /oauth2/authorization/google` should redirect to `accounts.google.com` with `redirect_uri=https://...interviewme-app/login/oauth2/code/google`. |
| R4 | Auto-link race — same email creates two Users (rare but possible) | Low | Medium | DB unique index on `email` already prevents duplicates; Tenant creation is idempotent within transaction; if collision, retry with disambiguation suffix. |
| R5 | Google API quota / outage | Low | Low | Display clear error, allow email/password fallback. No retry on our side. |
| R6 | Spring Security 6.4 minor API drift from docs | Low | Low | Lock `org.springframework.boot:spring-boot-starter-oauth2-client` to BOM; reference Spring Security 6.4 docs explicitly; integration test catches breakage. |
| R7 | Tenant name "Tenant of John Smith" disambiguation suffix doesn't scale to 1000s of John Smiths | Low | Low | `(2)`, `(3)`, ... up to 99; if 100+ collisions, fall back to `Tenant of John Smith [{shortUuid}]`. Probability negligible at our scale. |

---

## Performance Targets

| Metric | Target | Measurement |
|---|---|---|
| Callback handler latency p95 (excluding Google round-trip) | <300ms | Actuator `http.server.requests{uri="/login/oauth2/code/google"}` |
| Sign-in DB writes per fresh signup | 2 (Tenant + User) | Integration test asserts |
| Sign-in DB writes per existing-user link | 1 (User update) | Integration test asserts |
| JWKS cache hit rate after warmup | >99% | Spring's NimbusJwtDecoder caches by default |

---

## Environment Variables

| Variable | Where | Purpose | Secret? |
|---|---|---|---|
| `GOOGLE_OAUTH_CLIENT_ID` | DEV `.env`, PROD `.env`, `application.yml` reference | Google OAuth2 Client ID | No (semi-public) |
| `GOOGLE_OAUTH_CLIENT_SECRET` | DEV `.env`, PROD `.env`, `application.yml` reference | Google OAuth2 Client Secret | YES |

Per-environment values:
- **DEV:** Created in dedicated DEV Google Cloud project, redirect URI `https://dev-apps.fhgomes.com/interviewme-app/login/oauth2/code/google`.
- **PROD:** Created in production Google Cloud project, redirect URI `https://apps.fhgomes.com/interviewme-app/login/oauth2/code/google`.

Wired into:
- `src/others/docker/compose.yaml` (DEV) — `environment:` block of the app service.
- `src/docker-compose.yml` (PROD) — same.
- Reference both in `.env.example` (NEW file or update existing) so future developers know they exist.

Spring Boot `forward-headers-strategy` setting:
- `application.yml`: `server.forward-headers-strategy: framework`. (May already be set due to nginx subpath; verify and add if missing.)

---

## Success Criteria Verification

| Spec criterion | Verification |
|---|---|
| Google sign-in works end-to-end on DEV | Manual smoke + `e2e/.../google-signin.spec.ts` |
| Existing user auto-links | `GoogleOidcUserServiceTest.existingEmailUser_autoLinks` |
| `email_verified=false` rejected | `GoogleOidcUserServiceTest.emailNotVerified_throws401` |
| Cross-tenant isolation preserved | DB partial-unique index + `IdentityControllerTest` cross-tenant 403 (impossible to construct, but the test asserts the lookup is current-auth-bound) |
| i18n parity | `frontend/scripts/check-i18n-parity.ts` (verify exists; add if missing — small task) |
| Migration is reversible | Manual: liquibase rollback against DEV after first apply |

---

## Open Questions / Deferred Decisions

**Resolved during planning (lean answers from spec):**
- [x] Default role: USER (companies stay on existing /company/register).
- [x] picture sync: deferred.
- [x] Auto-link by email: yes, when `email_verified=true`.
- [x] /register layout: both Google + form, with OR divider.
- [x] Post-signup landing: same dashboard router as email/password.

**Deferred to future:**
- [ ] One-tap / FedCM: future wave when we have signal that redirect-flow is too slow.
- [ ] Microsoft / GitHub IdPs: separate spec; triggers `user_identity` table refactor + ADR-005.
- [ ] `GoogleSignInEvent` domain event: nice-to-have for audit dashboards; deferred.

---

## References

- Spec: `/var/opt/workspaces/interviewme/src/specs/018-google-oauth-signin/spec.md`
- Constitution: `/var/opt/workspaces/interviewme/src/.specify/memory/constitution.md`
- Wave 21 (DO NOT confuse): `/var/opt/workspaces/interviewme/src/specs/015-public-apis-oauth2/spec.md`
- Spring Security OAuth2 Client docs: https://docs.spring.io/spring-security/reference/servlet/oauth2/client/index.html
- Google OIDC discovery: https://accounts.google.com/.well-known/openid-configuration

---

## Sign-Off

**Planning Complete:** Yes.
**Constitution Validated:** All applicable principles satisfied.
**Ready for Implementation:** Yes.

**Recommended Next Command:** `/speckit.tasks` (already produced as `tasks.md` in this combined run).

---

**Plan Version:** 1.0.0
**Last Updated:** 2026-05-06
**Estimated Implementation Time:** ~2–3 days (one focused implementer)
