# Data Model: 039 Legal & Consent Compliance

## New table: `consent_record` (append-only)

Modeled after `oauth2_audit_log` (spec 020). NOT under Hibernate `tenantFilter` (written in anonymous contexts; same rationale as `llm_usage_event`).

| Column | Type | Null | Notes |
|---|---|---|---|
| id | BIGSERIAL PK | no | |
| consent_type | VARCHAR(32) | no | `REGISTRATION` \| `ANON_CHAT` \| `FORGET_ME` |
| terms_version | VARCHAR(16) | no | server-side constant, starts `1.0` |
| created_at | TIMESTAMPTZ | no | default now, UTC |
| ip_address | VARCHAR(45) | yes | XFF first hop, fallback remoteAddr; `ANONYMIZED` after forget-me |
| user_agent | VARCHAR(500) | yes | truncated; `ANONYMIZED` after forget-me |
| locale | VARCHAR(10) | yes | e.g. `en`, `pt-BR` (from Accept-Language / client) |
| user_id | BIGINT | yes | registered subject (no FK constraint — audit survives user deletion) |
| anon_session_id | VARCHAR(64) | yes | chat `session_token` UUID for anon consent |
| tenant_id | BIGINT | yes | tenant context when known (profile owner for anon chat) |
| metadata | JSONB | yes | e.g. `{"method":"google_oauth"}`, forget-me deletion counts |

**Indexes:** `idx_consent_record_user_id (user_id)`, `idx_consent_record_anon_session (anon_session_id)`, `idx_consent_record_type_created (consent_type, created_at)`.

**Append-only semantics:** repository exposes insert + read + a single `anonymizeSubject` `@Modifying` update (sets ip_address/user_agent to 'ANONYMIZED', nulls anon_session_id/user_id, stamps metadata). No delete.

## Modified DTO: `RegisterRequest` (common module)
- `+ Boolean termsAccepted` — `@NotNull @AssertTrue(message="validation.registration.termsAccepted.required")`
- `+ String locale` (optional, client hint for the consent record)

## Deletion targets of Forget-Me (existing tables)

| Table | Match key (anon) | Match key (logged-in) | Action |
|---|---|---|---|
| chat_session + chat_message | session_token ∈ provided tokens | — (account chats stay; covered by account deletion) | DELETE |
| job_application (leads) | chat_session_token ∈ tokens | candidate_email = JWT email | DELETE |
| visitor / visitor_session / visitor_chat_log | visitor_token = provided | contact_email = JWT email | DELETE |
| job_posting_visit | session_token ∈ tokens | — | DELETE |
| consent_record | anon_session_id ∈ tokens | user_id = JWT user | ANONYMIZE |
| llm_usage_event | — | — | KEEP (aggregate billing counters, no direct PII beyond ids; documented in policy) |

## Terms versioning
- Spring property `interviewme.legal.terms-version` (default `1.0`) + `interviewme.legal.effective-date` (default `2026-07-02`).
- Exposed via `GET /api/public/legal/meta` → `{ "termsVersion": "1.0", "effectiveDate": "2026-07-02" }`.
- Server stamps `terms_version` on every consent record — client never supplies it.
