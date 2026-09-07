# Feature Specification: Sign in / Sign up with Google

**Feature ID:** 018-google-oauth-signin
**Wave Target:** Wave 26
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0

---

## Overview

### Problem Statement

Today every new candidate or recruiter must complete a multi-field email + password registration form to use InterviewMe. This is a high-friction onboarding step versus the industry baseline (every modern SaaS — LinkedIn, Greenhouse, Lever, Notion — offers "Continue with Google" on the very first screen). For an AI-mediated talent marketplace where the value proposition is "be discovered fast", every avoidable click before reaching the dashboard is direct conversion drag. There is also a returning-user friction point: users who registered via email but who already have a Google session in their browser are forced to remember and type a password.

### Feature Summary

Add Google as a federated identity provider on the existing `/login` and `/register` pages. Backend implements the OAuth2 Authorization Code flow as a Relying Party (RP) using **Spring Security OAuth2 Client**. After Google returns identity claims (`sub`, `email`, `email_verified`, `name`, `picture`), the backend resolves to an existing `User`-by-email or creates a new `User` + `Tenant` pair, then issues our existing first-party HMAC JWT (the same one the email/password flow issues today). From the frontend's perspective, the post-callback session is identical to a normal email/password login — same `AuthResponse`, same role-based routing.

> **Important — distinguish from Wave 21 OAuth2 (already shipped).**
> - **Wave 21 (`015-public-apis-oauth2`)**: InterviewMe acts as an **OAuth2 Authorization Server / Identity Provider** that issues `client_credentials` tokens to ATS integrations. *Outbound* — we are the IdP for our own API. Uses `spring-boot-starter-oauth2-resource-server`.
> - **Wave 26 (this spec)**: InterviewMe acts as an **OAuth2 Client / Relying Party** consuming Google's IdP. *Inbound* — we trust Google's identity assertion. Uses `spring-boot-starter-oauth2-client`.
> Different mental model. Different Spring Security starter. Different chain. Future agents must NOT conflate the two — search history of `oauth2/**` already-permitted-paths to avoid path collisions.

### Target Users

- **New Professional (USER)** — clicks "Continue with Google" on `/register`, lands authenticated on `/dashboard` with a fresh tenant. Zero typing.
- **New Recruiter (COMPANY_ADMIN)** — currently uses `/api/v1/company/register` form. v1 of this spec does NOT cover Google for company registration — see Out of Scope. Future iteration ("I represent a company" toggle on first Google signup) can promote a new Google user to COMPANY_ADMIN.
- **Existing email/password user** — clicks "Continue with Google" on `/login`. If Google's email matches the existing User row, the row is auto-linked (Google `sub` stored on User) and the user is signed in. If Google's email does not match any account, a new tenant+user pair is created (signup-via-login fall-through, allowed).
- **Security-conscious user** — wants to manage linked identities from Settings (link / unlink Google).

---

## Constitution Compliance

Reference: `/var/opt/workspaces/interviewme/src/.specify/memory/constitution.md` (v2.4.0).

- **Principle 1 — Simplicity First (PASSED)**: We use Spring Security's first-class OAuth2 Client support. No hand-rolled HTTP calls to Google's endpoints. No new framework, no new SDK on the frontend (the Google button is a plain anchor to `/oauth2/authorization/google`, browser navigates, Spring handles state/PKCE/JWKS).
- **Principle 4 — Multi-Tenant Isolation (PASSED)**: Google-signup creates a brand new tenant. Tenant ID is assigned at User creation and propagates through the same `tenantFilter` JPA mechanism used today. `google_subject_id` is globally UNIQUE — Google `sub` from tenant A cannot collide with `sub` from tenant B by construction.
- **Principle 6 — Observability (PASSED)**: Every Google sign-in event logs `tenant_id` + `provider="google"` + `subject_hash` (sha256 truncated, never the raw sub) + `outcome={created|linked|already_linked|rejected_unverified|rejected_email_collision}`.
- **Principle 7 — Security (PASSED)**: Google's `email_verified=true` is mandatory; otherwise we 401. ID token signature validated against Google's JWKS via Spring Security's stock OIDC validator. CLIENT_SECRET in env vars only, never in git, distinct per environment. Auto-link happens only on `email_verified=true` AND the existing User was created via email/password (not via a different IdP — N/A in v1).
- **Principle 11 — Liquibase (PASSED)**: One timestamped migration adds `users.google_subject_id` (nullable, partial-unique) and relaxes `users.password_hash` to nullable.
- **Principle 8, 9, 13 (Multi-Tenant / Freemium / LinkedIn)** — N/A for this feature.

---

## User Scenarios

### Story 1 — New Professional signs up via Google (PRIMARY)

**Actor:** Visitor on `/register` (no account yet)
**Goal:** Become a fully-authenticated USER with the fewest clicks.
**Preconditions:** Has a Google account; not signed in to InterviewMe.

**Steps:**
1. Visitor opens `/interviewme-app/register`.
2. Sees the standard email/password form AND a "Continue with Google" button (with horizontal divider "OR" between).
3. Clicks "Continue with Google" → browser navigates to `accounts.google.com/o/oauth2/v2/auth?...&scope=openid%20email%20profile`.
4. Grants consent.
5. Google redirects back to `/interviewme-app/login/oauth2/code/google?code=...&state=...`.
6. Backend exchanges code for tokens, validates ID token, reads `email`, `email_verified`, `sub`, `name`.
7. No User row matches the email → backend creates Tenant (name: "Tenant of {Google name}", with disambiguation suffix on collision) + User (role=USER, `google_subject_id={sub}`, `password_hash=NULL`).
8. Backend issues first-party HMAC JWT.
9. Sets the JWT in `localStorage` via a tiny `/auth/google/callback?token=...` bounce (or via cookie + redirect; see plan.md decision).
10. Frontend lands on `/interviewme-app/dashboard`.

**Success Criteria:**
- Account created in <10s end-to-end including consent.
- Tenant + User rows visible in DB with correct `tenant_id` linkage.
- `auth_response.role === "USER"`.
- No password set (`users.password_hash IS NULL`).

### Story 2 — Existing email/password user auto-links via Google

**Actor:** USER who registered via email/password on a previous day; now on `/login`.
**Goal:** Sign in via Google without re-entering password; expect the same account.
**Preconditions:** User has a User row with `email = X` and `google_subject_id IS NULL`. Their Google account has the same email X with `email_verified=true`.

**Steps:**
1. User clicks "Continue with Google" on `/login`.
2. Google flow completes, backend gets `email=X`, `sub=Y`, `email_verified=true`.
3. Backend finds the existing User by email; `google_subject_id` is NULL → backend sets `google_subject_id=Y` on the User (auto-link) and persists.
4. Backend issues JWT, frontend redirects to dashboard appropriate to `user.role`.

**Success Criteria:**
- Same User row reused (no duplicate).
- `google_subject_id` populated.
- Subsequent Google logins by same Google account skip the link step (Story 3).

### Story 3 — Returning user signs in via Google (already linked)

**Actor:** USER whose `google_subject_id` is already populated.
**Goal:** Sign in.
**Preconditions:** As above.

**Steps:**
1. Click "Continue with Google" on `/login`.
2. Backend finds User by `google_subject_id` → returns existing row, issues JWT.

**Success Criteria:**
- p95 callback handler latency < 300ms (excluding Google round-trip).
- Single DB lookup `findByGoogleSubjectId`.

### Story 4 — Manual link from Settings

**Actor:** Authenticated USER who registered via email/password and wants to add Google.
**Goal:** Bind their Google account so future logins can skip password.

**Steps:**
1. Navigate to `/settings` → "Account" tab → "Linked Identities" section.
2. See "Google: Not linked" with a "Link Google" button.
3. Click → browser hits `/oauth2/authorization/google?intent=link` (state encodes the current user's id signed by us so the callback knows this is a link, not a sign-in).
4. Google flow completes; backend confirms the Google email matches the authenticated user's email OR confirms via consent screen if not (decision below).
5. Backend sets `google_subject_id` on the User row.
6. Settings page now shows "Google: Linked as `{maskedGoogleEmail}` — Unlink".

**Success Criteria:**
- Cannot link a Google account whose `sub` is already linked to a different User → 409 "This Google account is already linked to another InterviewMe user".

### Story 5 — Unlink Google (security guardrail)

**Actor:** USER with `google_subject_id` populated.
**Goal:** Remove Google as a sign-in method.
**Preconditions:** User has a `password_hash` set (otherwise unlinking would lock them out).

**Steps:**
1. Settings → Linked Identities → "Unlink Google" button.
2. If `password_hash IS NULL` → button is disabled with tooltip "Set a password first to avoid lockout" and a CTA to "Set password" (out of scope for this spec; reuse existing change-password flow).
3. If password is set → click → backend nulls `google_subject_id`, audit-log entry written.

**Success Criteria:**
- Unlink with no password → 400 "Set a password first".
- Unlink with password → 204 + UI updates to "Not linked".

### Edge Cases

- **`email_verified=false` from Google** — happens with some legacy Google Workspace accounts. Reject with 401 "Google email not verified". Never auto-create a User row.
- **Google email collision with existing user who has different `sub`** — User row has `google_subject_id=Y1`, Google now returns `sub=Y2` for the same email (rare — only if the Google account was deleted+recreated). Reject with 409 "Google account mismatch — sign in with email/password and re-link in Settings".
- **State token tampering / replay** — Spring Security OAuth2 Client handles via its built-in state nonce. We rely on it; no custom code.
- **Multi-tab consent flow** — same.
- **User cancels at Google's consent screen** — Google redirects back with `error=access_denied`; backend handles gracefully → bounce frontend to `/login?google_error=cancelled` with a friendly i18n alert.
- **Google CLIENT_SECRET leak / rotation** — operational, see Risks.

---

## Functional Requirements

### Core Capabilities

**REQ-001: Google "Continue" buttons on /login and /register**
- **Description:** Both pages MUST render a brand-compliant "Continue with Google" button. v1 button is a plain `<a href={`${BASE_URL}oauth2/authorization/google`}>` rendered with the standard Google branding (white background, Google G logo, label "Continue with Google").
- **Acceptance Criteria:**
  - Button visible on both `/login` and `/register`.
  - Click triggers full-page navigation to `/oauth2/authorization/google` (NOT an XHR/JSON call).
  - Button respects current i18n locale (label translated to en + pt-BR).
  - Brand assets stored locally in `frontend/public/google-g.svg` (no external image fetch).

**REQ-002: OAuth2 Authorization Code flow handled by Spring Security**
- **Description:** Backend MUST register Google as a `ClientRegistration`. Authorization endpoint, token endpoint, JWKS, and ID token validation are handled by Spring Security's stock OIDC support.
- **Acceptance Criteria:**
  - `application.yml` references `spring.security.oauth2.client.registration.google.{client-id,client-secret,scope=openid+email+profile}`.
  - `provider: google` (Spring Boot built-in) is used; no manual provider config.
  - Per-environment redirect URI:
    - DEV: `https://dev-apps.fhgomes.com/interviewme-app/login/oauth2/code/google`
    - PROD: `https://apps.fhgomes.com/interviewme-app/login/oauth2/code/google`
  - ID token signature validated against Google's JWKS (`https://www.googleapis.com/oauth2/v3/certs`) — never skipped.

**REQ-003: User resolution / creation on callback**
- **Description:** A custom `GoogleOidcUserService` (extending Spring's `OidcUserService`) MUST resolve incoming Google identity claims to a User row using this priority:
  1. Find by `google_subject_id == sub` → return existing User (Story 3).
  2. Else find by `email == email` (where `email_verified=true`):
     - If found AND `google_subject_id IS NULL` → set `google_subject_id=sub` on the existing User (auto-link, Story 2).
     - If found AND `google_subject_id` is set to a DIFFERENT sub → reject 409.
  3. Else create new Tenant + User (Story 1).
- **Acceptance Criteria:**
  - Reject with 401 if `email_verified=false`.
  - Auto-link only when User has no prior Google identity; never override an existing `google_subject_id`.
  - Tenant name on creation: `"Tenant of {Google name}"` with `(2)`, `(3)`, etc. suffix on collision.
  - New User defaults to `role="USER"` and `searchable_by_recruiters=false`.

**REQ-004: First-party JWT issued on success**
- **Description:** A `GoogleAuthenticationSuccessHandler` MUST mint our existing first-party JWT (HMAC, same `JwtService.generateToken(email, tenantId)` we use today) and deliver it to the frontend the same way `/api/auth/login` does today.
- **Acceptance Criteria:**
  - Token claims identical to email/password login (subject=email, tenant_id, role).
  - Delivery mechanism: redirect to `/interviewme-app/auth/google/callback#token={jwt}&role={role}` — the frontend `GoogleCallbackPage` reads the URL fragment, stores the token, and `useNavigate`s to the role-appropriate dashboard. Fragment (not query string) so the JWT never hits server logs / referer headers.

**REQ-005: Linked-identities endpoints (Story 4 + 5)**
- **Description:** Authenticated endpoints to list / link / unlink Google.
- **Endpoints:**
  - `GET /api/v1/me/identities` → `[{ provider: "google", linked: true|false, subjectMasked: "g***@gmail.com" | null, linkedAt: "..." | null }]`
  - `DELETE /api/v1/me/identities/google` → 204 if password set, 400 if not, 404 if not linked.
  - Linking is initiated via browser navigation to `/oauth2/authorization/google?intent=link` (NOT a JSON POST). The success handler reads `intent=link` from a signed state parameter and treats the callback as an attach instead of a sign-in.
- **Acceptance Criteria:**
  - All endpoints scoped by tenant via existing JwtAuthenticationFilter / TenantContext.
  - Cross-tenant attempt to unlink (impossible by construction since the JWT carries the tenant) → 403.

**REQ-006: i18n parity**
- **Description:** Every user-facing string MUST exist in en + pt-BR. New i18n namespace: extend existing `auth.json` (login/register) and `settings.json` (linked identities).
- **Acceptance Criteria:**
  - Keys to add: `auth.continueWithGoogle`, `auth.googleErrorCancelled`, `auth.googleErrorEmailNotVerified`, `auth.googleErrorAccountMismatch`, `settings.account.linkedIdentities.title`, `settings.account.linkedIdentities.google.notLinked`, `settings.account.linkedIdentities.google.linkedAs`, `settings.account.linkedIdentities.google.linkButton`, `settings.account.linkedIdentities.google.unlinkButton`, `settings.account.linkedIdentities.google.unlinkBlockedNoPassword`.

### User Interface Requirements

**REQ-UI-001: Google button placement and styling**
- "Continue with Google" button is full-width on mobile, full-width on the LoginPage left column on desktop. Above-the-fold on both `/login` and `/register`.
- Horizontal divider with "OR" / "OU" (i18n) separates Google button from email/password form.
- Standard Google branding: white background, 1px gray border, Google "G" SVG icon, 14px label.

**REQ-UI-002: Settings → Account → Linked Identities**
- New collapsible section in existing SettingsPage.
- Renders a table/list with one row per provider (v1: Google only).
- "Link" / "Unlink" buttons inline.
- `data-testid="linked-identities-google-link"` and `linked-identities-google-unlink`.

**REQ-UI-003: Callback bounce page**
- New route `/auth/google/callback` (frontend-only). Displays a centered spinner with text "Signing you in…" / "Entrando…". Reads `#token=…&role=…` from URL fragment, stores token, redirects to dashboard.

### Data Requirements

**REQ-DATA-001: User table schema additions**
- Add column `google_subject_id VARCHAR(64) NULL` to `users` (Google `sub` claim is up to ~21 chars in practice; 64 is generous).
- Add partial unique index: `CREATE UNIQUE INDEX idx_users_google_subject_id ON users(google_subject_id) WHERE google_subject_id IS NOT NULL;` — partial so multiple NULLs (email/password-only users) are allowed.
- Relax `users.password_hash` to nullable (Google-only users have no password).

**REQ-DATA-002: Audit logging**
- Reuse existing structured logging. Log every sign-in event with: tenant_id, user_id, provider="google", outcome (created | linked | already_linked | rejected_unverified | rejected_email_mismatch), sha256-truncated subject hash. Never log raw `sub` or full email.

---

## Success Criteria

The feature will be considered successful when:

1. **Google sign-in works end-to-end on DEV.**
   - Measurement: Manual smoke against DEV using Fernando's Google account → lands on dashboard with a fresh tenant. Run E2E `e2e/src/tests/auth/google-signin.spec.ts` (Playwright route mocking).

2. **Existing email/password users can auto-link via Google.**
   - Measurement: Integration test creates a User with email X + password, then triggers Google flow with mocked claims `email=X, email_verified=true, sub=Y` → assert User row updated with `google_subject_id=Y`, no duplicate row created.

3. **`email_verified=false` is rejected.**
   - Measurement: Integration test triggers Google flow with `email_verified=false` → assert 401 + no User row created.

4. **Cross-tenant isolation preserved.**
   - Measurement: Unit test asserts `google_subject_id` UNIQUE constraint at DB level + service layer rejects double-link.

5. **i18n parity verified.**
   - Measurement: en + pt-BR JSON files contain all keys listed in REQ-006. Lint check `frontend/scripts/check-i18n-parity.ts` (existing script — verify; if missing, add a minimal grep check to tasks).

6. **Migration is reversible.**
   - Measurement: `liquibase rollback` against DEV restores `password_hash NOT NULL` (after ensuring no NULL rows exist) and drops `google_subject_id`.

---

## Key Entities

### User (modified)

**New attributes:**
- `googleSubjectId: String?` — Google `sub` claim. Nullable. Globally unique when non-null.
- `passwordHash: String?` — relaxed to nullable to support Google-only users.

**Existing attributes unchanged:** `id`, `tenantId`, `email`, `role`, `searchableByRecruiters`, `createdAt`.

### Tenant (unchanged behavior, new creation path)

When a Google signup creates a fresh User, the same `Tenant` entity is created with `name = "Tenant of {Google name}"` (with `(N)` suffix for disambiguation if a tenant of that name already exists for a different user — first-write-wins, simple).

### LinkedIdentityView (read DTO, no entity)

Logical view returned by `GET /api/v1/me/identities`. v1 only models Google. Decision (see plan): we do NOT introduce a `user_identity` table yet — column-on-User is sufficient until we add Microsoft / GitHub / LinkedIn (specced separately).

---

## Dependencies

### Internal Dependencies

- Existing first-party JWT issuance (`JwtService.generateToken`) — reused.
- Existing `JwtAuthenticationFilter` chain — unchanged; Google flow joins as a new sub-chain (or extends the existing first-party chain via `.oauth2Login()`; decided in plan.md).
- Existing `UserRepository` — adds new method `findByGoogleSubjectId`.
- Existing tenant filter — new Users belong to a new tenant, no cross-tenant queries needed at sign-in time.

### External Dependencies

- **Google OAuth2 / OIDC** — `accounts.google.com` for authorization, `oauth2.googleapis.com/token` for token exchange, `www.googleapis.com/oauth2/v3/certs` for JWKS. Spring Boot has all of these built-in via `provider: google`.
- **Google Cloud Console** — manual one-time provisioning of an OAuth2 Client ID + Secret per environment. Authorized redirect URIs must include both DEV and PROD callback URLs.
- **`spring-boot-starter-oauth2-client`** — new Gradle dependency on the `backend` (or `sboot`) module. NOT to be confused with `spring-boot-starter-oauth2-resource-server` which is already on classpath for Wave 21.

---

## Assumptions

1. We use Google's standard OIDC / OAuth2 flow. No Google API Discovery / People API / Drive API is consumed — only the ID token claims.
2. Spring Security's stock `OidcUserService` correctly validates Google ID tokens against Google's JWKS — we trust the framework here.
3. All InterviewMe traffic flows through nginx + the `/interviewme-app/` subpath. The redirect URI registered in Google Cloud Console must include the subpath.
4. Existing first-party JWT format and lifetime are reused as-is. No refresh-token changes.
5. v1 default role for Google signups is `USER`. Companies still register via the existing `/company/register` form. (See Open Question 1.)
6. Spring Security 6.4 (current Spring Boot 4.x) ships with full OIDC client support out of the box.

---

## Out of Scope

The following are explicitly excluded from this feature (Wave 26):

1. **Other federated IdPs** — Microsoft, GitHub, Apple, LinkedIn-as-IdP. Each gets its own future spec; the column-on-User shortcut becomes a `user_identity` table at that point.
2. **SAML / enterprise SSO** — separate product surface.
3. **Account merge** — merging two existing InterviewMe accounts when a user accidentally created one via email and one via Google (different emails). Manual support process for v1.
4. **Removing email/password auth** — coexists; some users prefer it; the email/password chain stays.
5. **Profile photo sync from Google `picture` claim** — see Open Question 2; deferred.
6. **Google OAuth for Company registration (`COMPANY_ADMIN`)** — v1 keeps companies on the existing `/company/register` form. Open Question 1 addresses an "I represent a company" toggle; if approved, separate follow-up wave.
7. **Refresh-token rotation for Google** — we use Google's tokens only at the callback to mint our own JWT; we do not store Google's access/refresh tokens. (This is the simplest secure design.)
8. **MFA on top of Google** — out of scope; if Google MFA is enforced upstream, we inherit it implicitly.
9. **One-tap Sign-in / FedCM** — modern Google embedded prompts. v1 sticks to the redirect flow which works in any browser.
10. **Frontend-side Google SDK / `@react-oauth/google`** — explicitly avoided. Pure Spring Security redirect, simpler.

---

## Security & Privacy Considerations

### Security Requirements

- **CLIENT_SECRET handling:** Stored only in `.env` files (already gitignored). Distinct values per environment. Rotation is operational, can be done via Google Cloud Console + restart.
- **`email_verified=true` is mandatory.** Without it, no auto-create, no auto-link.
- **State / nonce:** Spring Security adds these by default. We do not disable them.
- **PKCE:** Spring Security OAuth2 Client supports PKCE for public clients; for our confidential client (we have a CLIENT_SECRET) PKCE is optional but recommended. Enabled via `client-authentication-method: client_secret_post` + Spring's default PKCE-when-supported behavior.
- **JWT delivery via URL fragment, not query string.** Fragment is never sent to the server / never appears in nginx access logs. Frontend reads it via `window.location.hash`.
- **Subject hash logging.** Raw Google `sub` is treated as a low-cardinality user identifier; we log a sha256 truncated to 16 hex chars for correlation, never the raw sub.
- **Rate limiting** — defer to Wave 23+ Phase 6 (already-roadmapped). Not blocking for v1; the consent flow is browser-driven so DoS surface is small.

### Privacy Requirements

- **Minimum scopes:** `openid email profile` only. We do NOT request `https://www.googleapis.com/auth/contacts.readonly` or any other scope that pulls Google data beyond identity.
- **No persistence of Google's tokens.** Access token / refresh token from Google are discarded after the callback — we only persist `google_subject_id`.
- **`picture` claim ignored** in v1 (see Open Question 2).
- **Email is stored** (already is, for email/password users). No new privacy concern.
- **Right to delete (LGPD/GDPR):** existing `account-delete` flow already nulls/cascades a User. Adding `google_subject_id` doesn't change that.

---

## Performance Expectations

- **Callback handler latency p95 < 300ms** (excluding Google's token-exchange round-trip, which is ~150–400ms wallclock to Google's edge).
- **JWKS fetch:** Spring Security caches Google's JWKS. First request after pod restart fetches once (~50ms), subsequent are cached.
- **DB writes per signup:** 2 (Tenant insert + User insert). Per existing-user link: 1 update.

---

## Error Handling

### Error Scenarios

**ERROR-001: Google returns `error=access_denied` (user cancelled at consent)**
- **User Experience:** Redirect to `/interviewme-app/login?google_error=cancelled`. LoginPage reads the query param and shows a dismissible info alert "Sign-in cancelled. Try again or use email and password."
- **Recovery Path:** Click button again or fill the email form.

**ERROR-002: `email_verified=false`**
- **User Experience:** Redirect to `/interviewme-app/login?google_error=email_not_verified`. Show alert "Your Google email is not verified. Verify it in your Google account and try again."
- **Recovery Path:** User verifies email at Google, retries.

**ERROR-003: Google email already linked to a different `sub` (Edge case)**
- **User Experience:** Redirect to `/login?google_error=account_mismatch`. Alert: "This email is registered with a different Google account. Sign in with email/password and re-link in Settings."
- **Recovery Path:** Email/password sign-in → Settings → Unlink old → Re-link.

**ERROR-004: Backend exception during user resolution (DB down, etc.)**
- **User Experience:** Redirect to `/login?google_error=internal`. Generic alert.
- **Recovery Path:** Retry; backend log captures the trace.

**ERROR-005: Unlink with no password set**
- **User Experience:** UI shows the Unlink button as disabled with a tooltip; if the user POSTs the endpoint directly, backend returns 400 with body `{ "code": "PASSWORD_REQUIRED", "message": "Set a password before unlinking Google to avoid lockout." }`.

---

## Testing Scope

### Test Categories

**Functional Testing (Backend):**
- Unit: `GoogleOidcUserService` resolution logic — all 5 branches (find-by-sub, auto-link, mismatch, fresh-create, rejected unverified).
- Unit: Tenant name disambiguation suffix logic.
- Integration (`@SpringBootTest`): full OIDC callback against a mocked Google JWKS + ID token. Use `OAuth2LoginAuthenticationFilter` test utilities.
- Integration: `IdentityController` link/unlink endpoints — happy path, no-password, cross-account, not-linked.

**Functional Testing (Frontend):**
- Unit (Vitest): GoogleCallbackPage parses fragment correctly, stores token, navigates.
- Unit: SettingsPage Linked Identities section renders correctly given various states.

**E2E Testing (Playwright):**
- `e2e/src/tests/auth/google-signin.spec.ts` — uses Playwright route interception to mock the Google authorization endpoint and the token endpoint; full flow from button click → dashboard.
- `e2e/src/tests/auth/account-linking.spec.ts` — link/unlink flow from Settings.

**Manual one-time:**
- Real Google account on DEV (smoke before prod): Fernando signs in with his real Google account, verifies tenant created, dashboard works.

---

## Clarifications Needed (Open Questions)

> Five open questions, each with a "lean: X" recommendation. Treat as defaults unless Fernando overrides.

**OQ-1 — Default role for fresh Google signups.**
Today `/register` creates a USER; `/company/register` creates a COMPANY_ADMIN. Should Google signups always be USER, or should we expose a USER/COMPANY_ADMIN toggle on the Google flow?
- **Lean: USER only in v1.** Companies still go through the existing `/company/register` form (which won't have Google in v1). A future iteration can add an "I represent a company" toggle inside the post-Google-signup onboarding step.

**OQ-2 — Sync Google's `picture` claim to profile photo.**
Google returns a `picture` URL (CDN-hosted avatar). Should we set `profile.photo_url` from it on first signup if the user has no photo?
- **Lean: NO in v1.** Privacy-friendlier and avoids Google CDN URL rot. User can paste their own photo URL later. Add a one-line note to the signup welcome banner: "Tip: add a photo in your profile."

**OQ-3 — Auto-link by email match (Story 2).**
Auto-linking is user-friendly but has a slight risk: if a malicious actor has a Google account with the same email as a victim's email/password User row, they could "claim" that account. This is mitigated by Google's `email_verified=true` requirement (Google has already verified ownership of that email).
- **Lean: YES, auto-link.** With `email_verified=true` enforced, the threat model is equivalent to a password-reset-via-email — both rely on email control. Acceptable.

**OQ-4 — Show ONLY Google button on `/register`, or both Google and email form?**
- **Lean: Both, with horizontal divider "OR".** Following industry convention. Removes nothing. Lets users choose.

**OQ-5 — Post-signup landing for Google users.**
Existing email/password users land on `/dashboard` (USER) or `/company/dashboard` (COMPANY_ADMIN). Should Google's first-time signups land on a Welcome / Pick-Tenant-Name onboarding step, or use the same dashboard router?
- **Lean: Same as email/password — straight to dashboard.** Tenant name is auto-generated; user can rename it in Settings later. Avoids extra step. Future iteration could add a one-screen onboarding banner.

---

## Risks

| Risk | Probability | Impact | Mitigation |
|------|-------------|--------|------------|
| CLIENT_SECRET leaked via .env commit | Low | High | `.env` is gitignored; secret rotated via Google Cloud Console + container restart; audit log on rotation. |
| Path collision with Wave 21 OAuth2 (`/oauth2/**` already permitAll on PublicApi chain) | Medium | Medium | Spring's OAuth2 Client uses `/oauth2/authorization/{registrationId}` and `/login/oauth2/code/{registrationId}` — different sub-paths, but the chain matcher must be tightened so `/oauth2/authorization/**` and `/login/oauth2/code/**` route to the OAuth2-Login chain (new Order(0) chain) NOT the Wave 21 `/oauth2/token` chain. Plan.md specifies this. |
| Tenant name collision when many users share a Google name "John Smith" | Low | Low | Suffix `(2)`, `(3)`, ... auto-applied. Users can rename in Settings. |
| Spring Security version skew — Spring Boot 4.x ships Spring Security 6.4 which has minor API changes vs 6.3 OIDC docs | Low | Low | Reference Spring Security 6.4 docs explicitly in plan; lock dependency to BOM. |
| Google rate-limits failed callbacks during testing (rare, but possible) | Low | Low | Use Playwright route mocking for E2E so we don't hammer Google's endpoints. |
| `email_verified=false` users blocked from sign-in cause confusion | Low | Medium | Clear error message + link to Google's "verify email" docs. |

---

## Notes

- The two OAuth2 worlds in this codebase MUST be navigated carefully:
  - **Wave 21** chain: `securityMatcher("/api/public/v1/**", "/oauth2/**", "/.well-known/**")` — we are the IdP/AS.
  - **Wave 26** chain (this spec): new chain with `securityMatcher("/oauth2/authorization/**", "/login/oauth2/code/**", "/auth/google/callback")` — we are the RP.
  - Plan.md spells out the exact matcher precedence so a malicious user cannot reach the Wave 26 OIDC validator with a Wave 21 token or vice versa.
- Wave 24 (BYOK) is in flight by another agent; it touches `LLMProviderConfig`, NOT `User` or `SecurityConfig`. No conflict expected. We should NOT touch any code under `src/` outside this spec dir.

---

## Revision History

| Version | Date | Changes | Author |
|---------|------|---------|--------|
| 1.0.0 | 2026-05-06 | Initial spec | im-spec-writer (combined) |
