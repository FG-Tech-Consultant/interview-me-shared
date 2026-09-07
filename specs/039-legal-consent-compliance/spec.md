# Feature Specification: Legal & Consent Compliance (Privacy Policy, Terms of Use, Consent Audit, Forget-Me)

**Feature ID:** 039-legal-consent-compliance
**Status:** Completed
**Created:** 2026-07-02
**Last Updated:** 2026-07-02
**Version:** 1.0.0

---

## Overview

### Problem Statement

The platform collects personal data (profiles, CVs, chat conversations, leads, IPs) and processes it through third-party integrations and multiple LLM providers, but today there is **no published Privacy Policy or Terms of Use**, no explicit consent capture at registration, no consent notice for anonymous visitors using the AI chats, and no self-service data-deletion path. This exposes the platform to LGPD (Brazil) / GDPR-style compliance risk and erodes user trust.

### Feature Summary

Publish versioned Privacy Policy and Terms of Use pages (full text in English and Portuguese pt-BR), require explicit acceptance at registration, show an implied-consent notice to anonymous chat users (recruiters/professionals), record every consent event in an append-only audit table (IP, user agent, locale, terms version, subject identity), and provide a "Forget Me" page where any data subject can request deletion of their tracked data.

### Target Users

- **Candidates / account owners** — register accounts, must accept terms; may later exercise deletion rights.
- **Anonymous visitors (recruiters, hiring managers, professionals)** — use public profile chat / job-fit chat without an account; must be informed that proceeding implies consent.
- **Platform operator (admin)** — needs an auditable consent trail to demonstrate compliance.

---

## Constitution Compliance

**Applicable Principles:**
- **Principle 1: Simplicity First** — legal pages are static i18n content served by the SPA; consent capture is a small append-only table + service, no new infrastructure.
- **Principle 4: Data Sovereignty and Multi-Tenant Isolation** — consent audit rows carry `tenant_id` where a tenant context exists; anonymous consent rows are keyed by anon session id. Schema change via Liquibase.
- **Principle 6: Observability and Debugging** — consent records ARE the audit trail; deletion requests are themselves audited. No PII in logs.
- **Principle 7: Security, Privacy, and Credential Management** — this feature is the privacy-compliance backbone; IP/user-agent stored only in the consent audit table for legal-proof purposes, redacted from logs.
- **Principle 11: Database Schema Evolution** — new table(s) via timestamp-named Liquibase changesets with rollback + `MARK_RAN` preconditions (Principle 15).
- **Principle 15: Migration Idempotency** — all `createTable`/`createIndex` guarded with `preConditions onFail="MARK_RAN"`.
- **Principle 16: DEV-First Deploy Gating** — ship DEV → health → smoke → then PROD.
- Others: N/A.

---

## User Scenarios

### Primary Use Cases

#### Scenario 1: New user registers and accepts terms

**Actor:** Candidate registering an account
**Goal:** Create an account, explicitly accepting Terms of Use and Privacy Policy
**Preconditions:** Registration page reachable; legal pages published

**Steps:**
1. User fills the registration form.
2. User sees an unchecked, mandatory checkbox: "I have read and accept the Terms of Use and Privacy Policy" with links opening each document (in the user's locale).
3. If the checkbox is not ticked, the Register button stays disabled (and the backend independently rejects the request).
4. User ticks the box and submits; account is created; a consent audit record is stored (type REGISTRATION, terms version, timestamp, IP, user agent, locale, user id, tenant id).

**Success Criteria:**
- Registration is impossible (UI and API) without acceptance.
- Exactly one consent audit record exists per successful registration.

#### Scenario 2: Anonymous recruiter uses the public profile chat

**Actor:** Anonymous recruiter/professional on a candidate's public profile or job-fit chat
**Goal:** Chat with the AI about a candidate/job while being informed about data processing
**Preconditions:** Public profile/job page open; no login

**Steps:**
1. Before the first message is sent, the chat shows a consent notice: "By continuing, you agree to our Terms of Use and Privacy Policy" with links.
2. The visitor sends their first message (= implied consent by proceeding).
3. The backend records a consent audit record (type ANON_CHAT, terms version, timestamp, IP, user agent, locale, anon session id, tenant id of the profile owner) — once per chat session.

**Success Criteria:**
- Notice visible before first interaction in both locales.
- One consent record per anonymous chat session (not per message).

#### Scenario 3: Data subject requests deletion ("Forget Me")

**Actor:** Registered user OR anonymous visitor who used the chat
**Goal:** Have all tracked data about them deleted
**Preconditions:** Forget-me page reachable from the legal pages and footer

**Steps:**
1. User opens `/legal/forget-me`.
2. Logged-in user: sees an explanation of what will be deleted and confirms with an explicit confirmation input. Anonymous visitor: the page uses the anon session identity stored in their browser to identify their data (chat sessions, consent records) and confirms.
3. System deletes/anonymizes the subject's tracked data (chat sessions/messages, leads tied to their email/session, consent records anonymized) and records a deletion audit record (type FORGET_ME) with proof metadata.
4. User sees a confirmation of the deletion result.

**Success Criteria:**
- After deletion, no personally identifying tracked data remains for that subject except the anonymized deletion-proof record.
- Deletion event is itself auditable.

#### Scenario 4: Visitor reads the legal pages

**Actor:** Any visitor
**Goal:** Read Terms of Use / Privacy Policy in their language
**Steps:**
1. Visitor opens `/legal/terms` or `/legal/privacy` (linked from footer, registration, and chat notice).
2. Content renders in the active locale (en or pt-BR) with a locale switch; shows document version and effective date.

### Edge Cases

- Registration API called directly without acceptance flag → 400 with machine-readable error; no user created; no consent record.
- Anonymous consent when the visitor blocks storage (no session id persistable) → consent still recorded per-session server-side; chat proceeds.
- Forget-me for an anonymous visitor with no recorded data → friendly "nothing to delete" response.
- Duplicate forget-me request → idempotent, reports already deleted.
- IP behind reverse proxy → use `X-Forwarded-For` first hop (nginx in front), fall back to remote address.
- Terms version bump in the future → new registrations record the new version (re-acceptance flow is out of scope now, but version field makes it possible).

---

## Functional Requirements

### Core Capabilities

**REQ-001:** System MUST publish Terms of Use and Privacy Policy pages, full text in English and Portuguese (pt-BR), versioned (starting v1.0) with effective date.
- **Acceptance Criteria:**
  - `/legal/terms` and `/legal/privacy` render publicly (no auth) in both locales.
  - Content covers: data collected; purpose limitation (data used only for recruiting/career-copilot purposes); third-party integrations (Google OAuth sign-in, LinkedIn data import, Cloudflare Turnstile, billing); AI processing routed through multiple LLM providers (OpenAI-compatible proxies, Anthropic Claude, Google Gemini, local Ollama) and what that means for submitted content; cookies/localStorage/session data; retention; LGPD/GDPR-style rights (access, correction, deletion/"forget me", portability); contact channel.

**REQ-002:** Registration MUST require explicit acceptance of both documents.
- **Acceptance Criteria:**
  - UI checkbox (default unchecked) with links; submit blocked until checked.
  - Backend rejects registration payloads without acceptance (`termsAccepted=true`) with 400 — UI bypass impossible.
  - Google OAuth signup records consent equivalently (the OAuth consent screen click-through is preceded by the same notice on our side).

**REQ-003:** Anonymous chat surfaces (public profile recruiter chat, job-fit chat) MUST display a consent notice before the first message and record consent once per anon session.
- **Acceptance Criteria:**
  - Notice with links visible in the chat UI before first send, both locales.
  - First message triggers server-side consent record (type ANON_CHAT) exactly once per session.

**REQ-004:** System MUST store consent events in an append-only audit store.
- **Acceptance Criteria:**
  - Fields: consent type (REGISTRATION | ANON_CHAT | FORGET_ME), terms version, accepted-at timestamp (UTC), IP address (proxy-aware), user agent, locale, user id (nullable), anon session id (nullable), tenant id (nullable), free-form metadata (JSONB).
  - No update/delete API for audit rows (forget-me anonymizes subject identifiers, never erases the audit fact).

**REQ-005:** System MUST provide a "Forget Me" page and API that deletes/anonymizes the subject's tracked data.
- **Acceptance Criteria:**
  - Deletes: anonymous chat sessions + messages for the subject's anon session; leads matching the subject's email (for logged users) or session; anonymizes IP/user-agent/subject ids on their consent records.
  - Records a FORGET_ME audit event with what was deleted (counts), keeping only anonymized proof.
  - Idempotent; confirmation step required in UI.

**REQ-006:** Legal pages MUST be referenced from: registration form, anonymous chat notice, and site footer/public pages; the terms text MUST reference the forget-me page.

### Data Requirements

**REQ-DATA-001:** Consent audit table with index on (user_id), (anon_session_id), (consent_type, created_at). Append-only semantics enforced at service layer.
**REQ-DATA-002:** Terms version is a string constant (e.g. "1.0") maintained server-side and returned to the frontend so UI and audit stay in sync.

---

## Success Criteria

1. **Consent coverage:** 100% of new registrations after deploy have a REGISTRATION consent record. Measurement: SQL count comparison users created vs consent rows.
2. **Anon chat coverage:** every new anonymous chat session has exactly one ANON_CHAT consent record. Measurement: SQL join chat sessions vs consent rows.
3. **Deletion works:** forget-me removes subject's chat/lead/consent-identity data and leaves an audit proof. Measurement: E2E test + SQL verification.
4. **Both locales complete:** en and pt-BR render full legal text with no missing i18n keys. Measurement: E2E asserts headings in both locales.

---

## Key Entities

### ConsentRecord (new — `consent_record` table)
- id (PK), consent_type (enum), terms_version, created_at (UTC), ip_address, user_agent, locale, user_id (nullable FK), anon_session_id (nullable), tenant_id (nullable), metadata (JSONB)
- Append-only. Forget-me sets ip_address/user_agent/anon_session_id/user_id to anonymized values.

### Existing entities touched
- Registration DTO gains `termsAccepted` (boolean, must be true).
- Anonymous chat session creation hooks consent recording.
- Leads / chat sessions / messages are deletion targets of forget-me.

---

## Dependencies

### Internal
- Existing registration flow (auth module), anonymous chat/chat_session, leads capture, i18n infrastructure (react-i18next en + pt-BR), nginx reverse proxy headers.

### External
- None new. (Cloudflare/Turnstile, OAuth, LLM providers are referenced by the policy text only.)

---

## Assumptions

1. Legal text is a solid LGPD/GDPR-informed draft written by the team, not attorney-reviewed; a professional review can replace the text later without schema change (version bump).
2. Anonymous identity = the existing anon chat session id persisted client-side; we do not fingerprint beyond IP/user-agent captured at consent time.
3. Re-acceptance on future terms-version bumps is out of scope now (version field enables it later).
4. Contact channel for privacy requests: the operator email (tech.fernando.gomes@gmail.com) until a dedicated address exists.

---

## Out of Scope

1. Cookie-consent banner for analytics (no third-party analytics cookies today).
2. Terms re-acceptance flow on version bump (future feature).
3. Full account self-deletion (deleting the whole tenant/profile) — forget-me targets *tracking* data (consent, chats, leads); account deletion remains a support-channel operation.
4. Attorney-reviewed legal language; DPO appointment; DPA documents for B2B tenants.
5. Data export (portability) automation — rights are documented, fulfillment stays manual for now.

---

## Security & Privacy Considerations

- IP + user agent are stored ONLY in the consent audit table (legal basis: legitimate interest/legal obligation to prove consent) — never logged in plain text elsewhere.
- Audit rows are append-only; no API exposes them publicly; admin-only access if surfaced later.
- Forget-me must not allow deleting *someone else's* data: logged users act on their own identity from JWT; anonymous visitors act only on the session id their browser holds.
- Multi-tenant: consent rows tied to tenant when applicable; anonymous rows keyed by profile-owner tenant for chat contexts.

---

## Error Handling

**ERROR-001:** Registration without acceptance → 400, message key `validation.registration.termsAccepted.required`; UI shows inline error.
**ERROR-002:** Consent recording failure during chat → chat proceeds (consent recording is best-effort, logged), never blocks the user; failure is logged for ops.
**ERROR-003:** Forget-me with nothing to delete → 200 with "nothing to delete" result payload.

---

## Testing Scope

**Functional Testing:**
- Backend: consent record creation on registration (accept true/false), anon chat consent once-per-session, forget-me deletion + idempotency, IP extraction proxy-aware.
- Frontend: checkbox gating, legal pages render in en/pt-BR, forget-me confirmation flow.

**User Acceptance Testing:**
- Register with/without checkbox; read both policies in both languages; anon chat shows notice; forget-me deletes and confirms.

**Edge Case Testing:**
- Direct API registration bypass attempt; duplicate forget-me; anon visitor with no data.

---

## Notes

Legal text drafted in-house referencing LGPD (Lei 13.709/2018) concepts and GDPR-style rights; explicitly mentions multi-LLM processing and integrations per user request.

---

## Revision History

| Version | Date | Changes | Author |
|---------|------|---------|--------|
| 1.0.0   | 2026-07-02 | Initial specification | Claude (PM pass from Fernando's requirements) |
