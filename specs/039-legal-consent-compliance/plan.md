# Technical Plan: 039 Legal & Consent Compliance

**Spec:** [spec.md](./spec.md) | **Data model:** [data-model.md](./data-model.md)

## Technical Context

- Backend: Spring Boot 4.x / Java 25, multi-module Gradle (`backend`, `common`, `ai-chat`, `sboot`). New code in `backend` module, package `com.interviewme.consent`.
- Frontend: React 18 + TS + MUI + react-i18next (en, pt-BR), Vite subpath `/interviewme-app/`.
- DB: PostgreSQL + Liquibase (timestamp XML changesets, MARK_RAN preconditions — Principle 15).
- Reverse proxy: nginx → IP via `X-Forwarded-For` first hop (existing pattern in `AuthController.resolveClientIp`, `PublicVisitorController`, `Oauth2AuditFilter`).

## Architecture Overview

### Backend components (new)

1. **`ConsentRecord`** entity + **`ConsentRecordRepository`** (`com.interviewme.consent`) — mirrors `Oauth2AuditLog` style; no tenant filter; insert/read + one `@Modifying anonymizeSubject` update.
2. **`ConsentAuditService`** (named to avoid bean-name clash with the existing OAuth2 PKCE `security.oauth2.ConsentService`)
   - `recordRegistrationConsent(userId, tenantId, ip, userAgent, locale, metadata)` — called by `AuthController` after successful register; and by Google OAuth success path for NEW users (metadata `{"method":"google_oauth"}`).
   - `recordAnonChatConsentIfAbsent(anonSessionToken, tenantId, ip, userAgent, locale, surface)` — idempotent (checks `existsByAnonSessionId`); called best-effort (try/catch, never blocks chat) from `PublicChatController` and `PublicJobFitController` on each message; inserts only once per session token.
   - `LegalProperties` (`interviewme.legal.terms-version`, `.effective-date`, `.contact-email`) — stamps version.
3. **`ForgetMeService`**
   - `forgetAnon(List<String> sessionTokens, String visitorToken, ip, ua, locale)` — deletes chat sessions/messages by token, job_applications by chat_session_token, visitor family by visitor_token, job_posting_visit by session_token; anonymizes consent rows; writes FORGET_ME record with counts in metadata. Idempotent.
   - `forgetLoggedUser(userId, email, + optional anon tokens)` — additionally deletes job_applications by candidate_email, visitor rows by contact_email, anonymizes consent by user_id.
4. **`LegalController`** (`/api/public/legal`) — `GET /meta` (terms version + effective date), `POST /forget-me` (anon payload). **`ConsentController`** (`/api/v1/consent`) — `POST /forget-me` authenticated variant.
5. **`RegisterRequest`** gains `@NotNull @AssertTrue Boolean termsAccepted` + optional `locale`. `AuthController.register` flow unchanged otherwise (Turnstile verify stays before service call; `@Valid` will now also enforce terms — acceptable ordering per existing test learnings: any @Valid failure returns 400 before captcha).
6. Repositories extended with deletion queries (`@Modifying`): `ChatSessionRepository`/`ChatMessageRepository` (by session_token list — may already exist via AccountDeletionRepository patterns), `JobApplicationRepository` (by chatSessionToken in / candidateEmail), `VisitorRepository` family, `JobPostingVisitRepository`. Native queries where tenantFilter would interfere (documented — deletion is subject-scoped, not tenant-scoped; Constitution P18-style comment).

### Liquibase

- `20260702120000-create-consent-record.xml` — createTable + 3 indexes, all wrapped in `preConditions onFail="MARK_RAN"`, with `<rollback>`; registered in `db.changelog-master.yaml`.

### Frontend components

1. **Legal content** — new i18n namespace `legal` (en + pt-BR JSON), structured as sections (`title`, `paragraphs[]`, lists) rendered by a shared `LegalDocumentPage` component (`returnObjects: true`). Content covers: data collected, purpose limitation, integrations (Google OAuth, LinkedIn import, Turnstile, billing), multi-LLM processing disclosure, cookies/localStorage, retention, LGPD/GDPR rights, forget-me link, contact.
2. **Routes** (public, in `App.tsx`): `/legal/terms`, `/legal/privacy`, `/legal/forget-me` → `TermsPage`, `PrivacyPage`, `ForgetMePage` (`src/pages/legal/`).
3. **RegisterPage**: mandatory checkbox (default unchecked) with links (open in new tab); submit disabled until checked; `termsAccepted: true` + `locale` in payload; notice under Google button ("By continuing you agree…").
4. **Chat consent notice**: small caption with Terms/Privacy links rendered above the input in the public profile chat (`ChatPanel`/`ChatWidget`) and job-fit chat (`JobFitChat`) — visible before first message.
5. **ForgetMePage**: explains scope; collects anon tokens from `localStorage` (`chat_session_*` keys, visitor token if stored); logged-in detection via token; confirmation step; calls anon or authed endpoint; renders deletion result counts; "nothing to delete" state.
6. **Footer/links**: add Terms/Privacy links to LandingPage footer area and legal pages cross-link each other + forget-me.

## API Contracts

```
GET  /api/public/legal/meta                → 200 { termsVersion, effectiveDate, contactEmail }
POST /api/public/legal/forget-me           → 200 { deletedChatSessions, deletedChatMessages, deletedLeads, deletedVisitors, deletedVisits, anonymizedConsents, nothingToDelete }
     body: { sessionTokens: string[], visitorToken?: string, locale?: string }
POST /api/v1/consent/forget-me   (JWT)     → 200 same shape; body: { sessionTokens?: string[], confirmEmail: string }  // must equal JWT email
POST /api/auth/register                    → 400 when termsAccepted != true (fieldErrors.termsAccepted)
```

## Key decisions

1. **Consent capture at controller layer** (has `HttpServletRequest`), service stays HTTP-free — matches Turnstile/visitor patterns.
2. **Idempotent anon consent via `existsByAnonSessionId`** rather than hooking session-creation internals — simpler, once-per-session guaranteed, chat never blocked (best-effort try/catch + log).
3. **Google OAuth consent**: recorded only for newly-created users in the OAuth success path; UI shows implied-consent notice next to the Google button. (Click-through implied consent, documented in metadata.)
4. **Forget-me trusts only what the subject can prove**: anon = tokens their browser holds; logged-in = identity from JWT (confirmEmail double-check). No email-based anon deletion (prevents deleting others' data); those requests go to the contact channel per the policy text.
5. **llm_usage_event kept** — aggregate billing counters; policy discloses retention of non-identifying usage aggregates.
6. **No feature flag** — compliance features must be always-on (Principle 17 applies to premium features; this is not one).

## Implementation deltas (recorded post-build)

- Service named `ConsentAuditService` — `consentService` bean name was already taken by the OAuth2 PKCE consent service (spec 017).
- Company registration (`/api/v1/company/register`) also gated: `CompanyRegistrationRequest.termsAccepted` + checkbox on CompanyRegisterPage + consent row (metadata `method=company_registration`). Controller-level `@Transactional` removed there so the REQUIRES_NEW consent write sees the committed user.
- Anon forget-me accepts `visitorTokens` (list, per-slug tokens) instead of a single `visitorToken`.
- Frontend token collector uses the real storage keys: `chat_session_<slug>` (localStorage), `jobFitChat:<slug>` + `im-visit-session-token` + `visitor_token_<slug>` (sessionStorage).

## Risks

- Adding required `termsAccepted` breaks any old client/e2e fixture calling register — mitigate: update e2e helpers (`registerCompanyAdminViaAPI`, fixtures) same change.
- Deletion queries across tenant filter — use native queries + P18-style comments; deletion is subject-initiated and subject-scoped.
- Legal-text i18n JSON is large — keep it its own namespace to avoid bloating `common`.

## Testing

- Backend unit/webmvc: register rejects missing/false termsAccepted; consent row written on success; anon consent idempotency; forget-me deletes + anonymizes + idempotent; XFF IP extraction.
- E2E (dev): legal pages render en/pt-BR; register checkbox gating; API 400 without acceptance; chat notice visible; forget-me page flow (anon, nothing-to-delete path + with-data path).

## Rollout

DEV-first (Principle 16): bump MINOR (v1.66.0) → buildImage → DEV compose → health → smoke + feature E2E → commit/push → PROD promote.
