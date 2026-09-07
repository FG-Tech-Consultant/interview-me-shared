# Feature Specification: Bring Your Own Key (BYOK) LLM Provider

**Feature ID:** 016
**Status:** Proposed (open Qs pending Fernando)
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 0.1.0
**Target wave:** Wave 24 (v1.42.0 minor)
**Related:** ADR-004 (encryption-at-rest pattern, this folder), ADR-003 (envelope-encryption precedent in spec 015)

---

## Overview

### Problem Statement

Today every LLM call from InterviewMe — recruiter chat, exports, LinkedIn analyzer, application chat, job-fit chat — routes through one shared default provider (`claude-proxy` in PROD via `AI_DEFAULT_PROVIDER=openai` + `OPENAI_BASE_URL=http://host.docker.internal:3457/v1`). The platform pays the bill for every token. As soon as the user base grows past Fernando's own usage, this is unsustainable: a single power user running long recruiter chats or generating decks can blow the platform's monthly Claude quota.

The platform also imposes coin-based limits on free-tier users to throttle that cost back. But power users — especially professionals already paying OpenAI / Anthropic / Google for their own subscription — would happily plug their **own** API key in exchange for **uncapped** usage. That removes the platform's marginal cost AND removes the friction of "I ran out of coins, why is my chat blocked."

The current AI Settings UI (`SettingsPage.tsx` Tab "AI") lets a user pick a provider and a chat model, but only from the providers the **platform** has configured (the `LlmRouterService.clients` map populated by `@ConditionalOnProperty(name = "ai.openai.api-key")` etc.). There is no place for the user to supply *their* key. There is no encrypted-at-rest mechanism for user-owned secrets. There is no logic in `LlmRouterService` to swap in a per-user RestClient with a per-user `Authorization: Bearer <user-key>`.

We need to close that gap: let any authenticated user save their own provider + model + API key in AI Settings, encrypt the key at rest, and have all subsequent LLM calls for that user route through their config, bypassing both the platform proxy AND the coin debit.

### Feature Summary

Add a per-user "Bring Your Own Key" (BYOK) configuration accessible from the existing **Settings → AI** tab. UI shows three new fields under (or replacing) the current provider/model controls: **Provider** (select), **Model** (text), **API Key** (write-only password input). A "Test connection" button calls a backend probe that does a 1-token completion against the user-supplied config and returns 200/error before saving. A "Save" button persists `(provider, model, encryptedApiKey, iv, aad)` keyed by `user_id`.

Backend extends `LlmRouterService` with a `routeForUser(userId, ...)` path: if the user has an active `user_llm_config`, the router builds a fresh `LlmClient` adapter pointed at that user's provider with that user's decrypted key for the duration of one call. If no user config exists, the existing platform default applies. BYOK calls **skip** the coin-debit branch in `ChatService` (and any other coin-charging service) — the user is paying their provider directly, no platform-side credit accounting needed. Every call still emits an audit row tagged `BYOK_USER` (vs. `PLATFORM_PROXY`) so we can prove who used what for billing/forensics later.

### Target Users

- **Power users / paid OpenAI/Claude subscribers** who want unlimited recruiter chat and exports without burning coins.
- **Privacy-leaning users** who prefer their data flow through their own provider account rather than the platform's shared proxy.
- **Platform owner** (Fernando) who wants the marginal cost of LLM tokens to scale with users-who-bring-keys, not with users-who-use-the-shared-proxy.

### Non-goals (v1)

- **No company/tenant-shared BYOK.** v1 is per-USER only. A future "company key shared by all recruiters in tenant 17" is a different feature with org admin permissions and a different UI surface.
- **No BYOK for embeddings.** `OllamaEmbeddingClient` and `OpenAiEmbeddingClient` stay on platform config — embeddings are platform-side RAG infrastructure, not user-facing chat. Re-evaluate when we hit cost pain on embeddings specifically.
- **No proxy / passthrough mode for `claude-proxy` itself.** BYOK targets real provider endpoints (`api.openai.com`, `api.anthropic.com`, `generativelanguage.googleapis.com`, user-hosted Ollama). Sending a user's key to the local `claude-proxy` makes no sense — the proxy uses Claude CLI auth, not API keys.
- **No multi-key per user.** One active BYOK config per user. To swap providers, overwrite. Future work could support "BYOK profile per workspace."
- **No master-key rotation runbook.** Adopting AES-256-GCM with a separate `LLM_BYOK_MASTER_KEY_B64` env var is in scope; rotating that master key (re-encrypting every user's stored key) is explicitly Phase 2.
- **No retroactive backfill.** Existing users start with no `user_llm_config`. They opt in by filling the new form.
- **No per-feature BYOK gating.** If a user has BYOK, ALL their LLM-mediated features use it (chat + exports + LinkedIn analyzer + job-fit). No "use BYOK for chat but platform for exports" toggle in v1.
- **No coin REFUND on opt-in.** Coins already spent before the user added BYOK are not refunded. BYOK is forward-looking from the moment of save.

---

## Constitution Compliance

- **Principle 1 (Simplicity First):** One new table, one new service, one envelope-encryption helper qualifier reused from spec 015's pattern. No new container, no new auth surface, no new module. Bind to the existing AI Settings tab; do not add a new top-level page.
- **Principle 4 (Multi-Tenant Isolation):** `user_llm_config` is per-`user_id` but **also stores `tenant_id` denormalized** for query-by-tenant forensics and to align with the "every tenant-owned entity has tenant_id" convention. The active tenant filter (`tenantFilter`) applies on read. Cross-tenant reads of another user's BYOK config are 403 by JPA filter + service-layer assertion (same gate locked in `LeadsService.updateStatus` and Wave 21's PublicApiTenantIsolationTest).
- **Principle 5 (AI Integration / Cost Tracking):** BYOK calls still emit a row in the existing chat/export audit trail (today: `ChatMessage` + visitor logging includes `LlmRequest` JSON; we extend that with a `source` discriminator: `PLATFORM_PROXY | BYOK_USER`). The platform can prove per-user usage independent of who pays, which preserves the constitution's cost-tracking commitment even when the platform isn't the payer.
- **Principle 7 (Security, Privacy, Credential Management):** API keys encrypted at rest with AES-256-GCM via a new `byokKeyEnvelopeService` qualifier (separate master key from JWK, see ADR-004). Write-only at the API surface — no GET ever returns the plaintext key. Never logged, never echoed.
- **Principle 8 (Multi-Tenant Architecture):** Users are tenant-scoped; cascade behavior on user delete cascades to `user_llm_config`. Soft-delete of a user blocks BYOK lookups via the existing `deletedAtIsNull` pattern.
- **Principle 9 (Freemium / Coins):** BYOK calls do **not** debit the wallet. `ChatService.processMessage` short-circuits the `freeTierService.tryConsumeFreeTier(...)` + `coinWalletService.spend(...)` block when a BYOK config is active for the calling user. Wallet balance and free-tier counters are untouched.
- **Principle 10 (Modularity):** New code lives in: a new `byok` sub-package under `backend/src/main/java/com/interviewme/byok/` (entity, repo, service, controller, DTOs); `KeyEnvelopeService` already in `backend/.../security/jwk/` is reused but parameterized by qualifier; `LlmRouterService.completeWithRequest(...)` is extended in-place (no breaking change to existing call sites). No service exceeds 500 LOC.
- **Principle 11 (Database Schema Evolution):** New table ships as `yyyyMMddHHmmss-add-user-llm-config.xml` Liquibase changeset with `<rollback>`. One logical change. Master changelog updated.

---

## Personas Affected

- **Professional / Candidate** — primary, opts in to BYOK from Settings → AI.
- **Company Admin / Recruiter** — same surface, same flow; their BYOK is per-user, not shared with the company.
- **Platform Admin (Fernando)** — gains an admin endpoint to inspect "users with BYOK enabled" + their provider (no key exposure ever, only `{userId, provider, model, hasApiKey: true}`); helpful for debugging "why didn't this user's chat work?"

---

## User Stories

1. **As a professional**, I want to configure my own LLM provider, model, and API key in AI Settings so my recruiter chat usage is uncapped and the platform doesn't pay for my tokens.
2. **As a security-conscious user**, I want my API key to be **write-only** — once saved, the input field shows a masked placeholder ("•••• stored") and the key is never returned by any GET endpoint.
3. **As a careful user**, I want a **"Test connection"** button next to the form that validates my (provider + model + key) tuple against the actual provider before I save it, so I don't end up with a broken config that silently fails on my next chat.
4. **As a user who already paid for the platform with coins**, I want my coin wallet to **stop being debited** the moment I save a working BYOK config — but I do NOT expect a refund on past spending.
5. **As a platform owner**, I want every BYOK-routed LLM call to be tagged in the audit trail (`source = BYOK_USER`) so I can disambiguate platform-paid vs. user-paid traffic when reviewing usage and billing.
6. **As a user who wants to stop using BYOK**, I want a "Reset to platform default" button that deletes my config row and routes me back to the shared proxy + coin model with one click.

Priority: 1, 2, 3, 5 are MUST. 4 is MUST (the whole reason BYOK exists). 6 is MUST (reversibility — without it, opt-in becomes scary).

---

## Acceptance Criteria

### AC-1 — Encrypted persistence
After a user saves a BYOK config with `apiKey = "sk-test-abc123"`, a direct DB inspection (`SELECT encrypted_api_key, iv FROM user_llm_config WHERE user_id = ?`) returns:
- `encrypted_api_key` is `BYTEA`, length > plaintext length (AES-GCM tag adds 16 bytes), and bytewise unequal to UTF-8(`sk-test-abc123`).
- `iv` is exactly 12 bytes.
- `aad` (denormalized into the row OR computed deterministically from `("byok:" + userId)` on the fly) binds the row.
Maps to story 1, 2.

### AC-2 — Write-only API surface
- `GET /api/v1/ai-settings/byok/me` returns `{provider: "openai", model: "gpt-4o-mini", hasApiKey: true, updatedAt: "..."}` with **no `apiKey` field at all** — not the plaintext, not the ciphertext, not a masked stub. The field is absent from the JSON schema.
- `PUT /api/v1/ai-settings/byok/me` accepts `{provider, model, apiKey?}`. If `apiKey` is omitted/null/empty AND a row already exists, the existing key is preserved (allows updating only provider/model). If `apiKey` is present, it replaces the encrypted value.
- `DELETE /api/v1/ai-settings/byok/me` deletes the row → user reverts to platform default. 204 No Content.
Maps to story 2, 6.

### AC-3 — Test connection probe
- `POST /api/v1/ai-settings/byok/test` accepts `{provider, model, apiKey}` (all required, all in body, NEVER persisted by this endpoint). Server attempts a minimal completion (`max_tokens=1`, prompt=`"OK"`) against the user-supplied config.
- 200 OK `{ok: true, latencyMs, sampleResponse: "..."}` if the provider returns a valid completion.
- 400 `{ok: false, error: "INVALID_API_KEY" | "PROVIDER_UNREACHABLE" | "MODEL_NOT_FOUND" | "RATE_LIMITED"}` with a problem-details body for any failure. The error codes are discriminated so the UI can show a precise message.
- The test endpoint **never writes** the key anywhere — not to DB, not to logs (key is redacted as `***` in the request log), not to the audit trail.
Maps to story 3.

### AC-4 — Routing to user provider
- After a user with BYOK active sends a chat message via `POST /api/profiles/{slug}/chat`, the resulting `ChatMessage.llmProvider` and `ChatMessage.llmModel` reflect the BYOK provider/model, NOT the platform default.
- The HTTP request to the provider (verifiable via integration test using WireMock) carries `Authorization: Bearer <decrypted-key>`, where `<decrypted-key>` matches the plaintext the user originally saved.
- The platform's `claude-proxy` URL is NOT contacted for that request (verified by absence of any request to `host.docker.internal:3457` in the test recording).
Maps to story 1.

### AC-5 — Coin wallet untouched on BYOK
- A user with `coin_balance = 100` and BYOK active sends 5 chat messages. After the 5th: `coin_balance = 100`, `coin_transaction` table has zero new SPEND rows for that user, `free_tier_usage` counter for `CHAT_MESSAGE` did NOT increment.
- A user with BYOK active and `coin_balance = 0` can still chat indefinitely (no `ChatQuotaExceededException`).
- If BYOK is then removed (`DELETE /api/v1/ai-settings/byok/me`), the very next chat reverts to debiting coins exactly as today.
Maps to story 4.

### AC-6 — Audit trail discrimination
- After a chat message routed via BYOK lands, the existing audit channel (`ChatMessage` row + visitor log if applicable) has a new `llm_source` column = `BYOK_USER` (vs. existing-default `PLATFORM_PROXY`).
- Querying `SELECT count(*) FROM chat_message WHERE llm_source = 'BYOK_USER' AND tenant_id = 17` is fast and indexed (`(tenant_id, llm_source, created_at)`).
Maps to story 5.

### AC-7 — Tenant gate
- User A (tenant 17) cannot read User B's (tenant 22) BYOK config via any API path — returns 403, not 404, not stack trace.
- The Hibernate `tenantFilter` applies to `user_llm_config` reads. Service-layer assertion `config.tenantId == authenticatedUser.tenantId` is the second gate.
- Integration test `UserLlmConfigTenantIsolationTest` proves cross-tenant 403 on every endpoint.
Maps to constitution Principle 4 + 8.

### AC-8 — Cascade on user delete
- DELETE `/api/v1/account` (existing `deleteAccount` flow) cascades to `user_llm_config` via `ON DELETE CASCADE` foreign key.
- Verified by integration test: create user, save BYOK, delete account, assert `SELECT count(*) FROM user_llm_config WHERE user_id = ?` returns 0.
Maps to story 1 + GDPR-shaped expectations.

### AC-9 — Failure recovery on bad BYOK config
- If a user's saved BYOK key is revoked at the provider (e.g., user rotated their OpenAI key without updating us), the next chat call returns a clean 503 `{type: ".../problems/byok-provider-unavailable", title: "Your BYOK provider rejected the call", detail: "Update your API key in Settings → AI"}`.
- The user is NOT silently fell-back to the platform proxy (that would surprise-bill the platform). The user is NOT charged coins for the failed call.
- A flag on `user_llm_config` (`last_test_status: OK | FAILED, last_test_at`) is updated so the AI Settings page can show a "your BYOK is currently failing — re-test" warning banner.
Maps to story 3 + 4.

---

## Surface Area

### Backend

**New package:** `backend/src/main/java/com/interviewme/byok/`
- `model/UserLlmConfig.java` — JPA entity, `@FilterDef("tenantFilter")`.
- `repository/UserLlmConfigRepository.java` — `Optional<UserLlmConfig> findByUserId(Long userId)`, `void deleteByUserId(Long userId)`.
- `service/UserLlmConfigService.java` — wraps encrypt/decrypt via `KeyEnvelopeService` qualifier `byokKeyEnvelopeService`. Exposes:
  - `Optional<UserLlmConfig> getActiveConfig(Long userId)` (returns metadata only, no key)
  - `Optional<DecryptedConfig> resolveForCall(Long userId)` (returns `(provider, model, plaintextKey)` for the duration of one LLM call — caller MUST NOT persist or log the result)
  - `void save(Long userId, Long tenantId, String provider, String model, String apiKey)` (encrypts, upserts)
  - `void delete(Long userId)`
  - `TestConnectionResult test(String provider, String model, String apiKey)` — never touches DB
- `service/UserLlmConfigBootstrapper.java` — generates a transient `LlmClient` adapter from `(provider, model, apiKey)` for one call. NEW — separate from `LlmRouterService.clients` map (which only holds platform-configured singletons).
- `controller/UserLlmConfigController.java` — `@RequestMapping("/api/v1/ai-settings/byok")` with `GET /me`, `PUT /me`, `DELETE /me`, `POST /test`. All four require `@PreAuthorize("isAuthenticated()")`.
- `dto/UserLlmConfigResponse.java` (record, no apiKey field)
- `dto/UserLlmConfigUpdateRequest.java` (record, optional apiKey)
- `dto/TestConnectionRequest.java` / `TestConnectionResponse.java`

**Extended files:**
- `ai-chat/src/main/java/com/interviewme/aichat/service/LlmRouterService.java`
  - New method: `LlmCompletionResult completeForUser(Long tenantId, Long userId, String systemPrompt, List<LlmChatMessage> history)` that consults `UserLlmConfigService.resolveForCall(userId)` first. If present, builds a one-shot `LlmClient` via `UserLlmConfigBootstrapper`, calls it, and tags the response with `source = BYOK_USER`. Else falls back to the existing `completeWithRequest(...)` path tagged `source = PLATFORM_PROXY`.
- `backend/src/main/java/com/interviewme/service/ChatService.java`
  - Around line 142-146 (where `tenantSettingsService.getAiProvider(tenantId)` is consulted today), add a BYOK branch BEFORE the coin-debit step. If BYOK active for the calling user, skip `freeTierService.tryConsumeFreeTier(...)` and `coinWalletService.spend(...)`. Use `llmRouter.completeForUser(...)` instead of `completeWithRequest(...)`.
  - Public chat (`POST /api/profiles/{slug}/chat`) is by an unauthenticated visitor — there is NO calling user there. **BYOK only applies to authenticated user-initiated AI calls.** Public profile chat continues to use the profile owner's tenant settings + platform default + visitor's coin debit (which today comes from the profile-owner's wallet). This is documented in Open Question 3.
- Other LLM-using services (`JobFitChatService`, `ApplicationChatService`, `JobPostingAiService`, exports) follow the same pattern — same one-line replacement: if authenticated user has BYOK, use it.
- `aichat/client/LlmResponse.java` — add `source: LlmSource` enum field (`BYOK_USER | PLATFORM_PROXY`).
- `aichat/model/ChatMessage.java` — add `llm_source VARCHAR(16)` column.

**Encryption helper:**
- `backend/src/main/java/com/interviewme/security/jwk/KeyEnvelopeService.java` is the existing class (Wave 22). For BYOK we need a SECOND instance bound to a different env var. Approach (locked in ADR-004):
  - Refactor `KeyEnvelopeService` constructor to accept the env-var-name as a parameter, OR
  - Keep it as-is for OAuth2 JWK and add a sibling `ByokKeyEnvelopeService` reading `LLM_BYOK_MASTER_KEY_B64`, OR
  - Make `KeyEnvelopeService` a generic `@Component` and create two `@Bean`-qualified instances in a `@Configuration`.
  ADR-004 picks option 3 (generic class, two beans).

### Frontend

**Extended file:** `frontend/src/pages/SettingsPage.tsx` (Tab 2 "AI" — currently lines 247-330).

Change the existing "AI" tab from "pick provider+model from platform list" to a more flexible form:
- Section A — "**Use platform default**" (radio): keeps current behavior (provider/model overrides at tenant level only). This preserves the existing tenant-level override path.
- Section B — "**Use my own provider (BYOK)**" (radio):
  - Provider select: `OpenAI | Anthropic Claude | Google Gemini | Custom OpenAI-compatible URL` (Ollama URL falls under custom).
  - Model: text input (placeholder = provider's typical default, e.g. `gpt-4o-mini`).
  - API Key: password-type input. If a key is already saved, placeholder = `"•••• stored — leave blank to keep current"`, and the field is empty. Submitting empty preserves the stored key; typing replaces it.
  - Custom-URL field (shown only if provider == "Custom"): URL input, e.g. `http://localhost:11434/v1`.
  - "Test connection" button — disabled until at least provider + model + (apiKey if input is dirty) are filled. Calls `POST /api/v1/ai-settings/byok/test`. Shows toast or inline alert.
  - "Save" button — calls `PUT /api/v1/ai-settings/byok/me`.
  - "Reset to platform default" button — calls `DELETE /api/v1/ai-settings/byok/me` and switches the radio back to Section A.
- Banner: if `byok.last_test_status == FAILED`, show a yellow Alert: "Your BYOK is currently failing. Re-test or re-save your key."

**New file:** `frontend/src/api/byokApi.ts` — typed REST client for the four endpoints. Types: `BYOKConfigResponse`, `BYOKUpdateRequest`, `TestConnectionResult`. **Never** has an `apiKey` field on response types.

**i18n:** new keys in `frontend/src/locales/{en,pt-BR}/settings.json` under namespace `settings.ai.byok.*`:
- `byok.title`, `byok.description`, `byok.provider`, `byok.model`, `byok.apiKey`, `byok.apiKeyPlaceholder`, `byok.apiKeyStored`
- `byok.testConnection`, `byok.testSuccess`, `byok.testFailed.invalidKey`, `byok.testFailed.unreachable`, `byok.testFailed.modelNotFound`, `byok.testFailed.rateLimited`
- `byok.save`, `byok.saved`, `byok.reset`, `byok.resetConfirmed`
- `byok.lastTestFailedBanner`
- `byok.usePlatform`, `byok.useOwn`
- `byok.customUrl`, `byok.customUrlPlaceholder`

**Test IDs (locked in `data-testid`):**
- `byok-radio-platform`, `byok-radio-own`
- `byok-provider-select`, `byok-model-input`, `byok-apikey-input`, `byok-customurl-input`
- `byok-test-button`, `byok-save-button`, `byok-reset-button`
- `byok-test-result`, `byok-failed-banner`

### Database

New table `user_llm_config`:

```sql
CREATE TABLE user_llm_config (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL UNIQUE REFERENCES users(id) ON DELETE CASCADE,
    tenant_id BIGINT NOT NULL,
    provider VARCHAR(32) NOT NULL,         -- 'openai' | 'claude' | 'gemini' | 'custom-openai'
    model VARCHAR(128) NOT NULL,
    custom_base_url VARCHAR(512),          -- nullable, only set for provider='custom-openai'
    encrypted_api_key BYTEA NOT NULL,      -- AES-256-GCM ciphertext + tag
    encryption_iv BYTEA NOT NULL,          -- 12-byte IV
    last_test_status VARCHAR(8),           -- 'OK' | 'FAILED' | NULL (never tested)
    last_test_at TIMESTAMPTZ,
    last_test_error VARCHAR(64),           -- 'INVALID_API_KEY' | etc., null when OK
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_user_llm_config_tenant_id ON user_llm_config(tenant_id);
-- user_id is already UNIQUE
```

Liquibase changeset name: `yyyyMMddHHmmss-add-user-llm-config.xml`. With `<rollback>` dropping the table.

**Existing-table addition:**
- `chat_message` adds column `llm_source VARCHAR(16)` (nullable, default null for legacy rows; new rows always set it). Liquibase changeset `yyyyMMddHHmmss-add-chat-message-llm-source.xml`.

### Configuration

New env vars (added to `interview-me-prj/.env` (gitignored) and `interview-me-prj/others/docker/.env`, plus `.env.example` with placeholder):

- `LLM_BYOK_MASTER_KEY_B64` — 32 bytes base64, generated with `openssl rand -base64 32`. **Distinct from `OAUTH2_JWK_MASTER_KEY_B64`** (security separation per ADR-004).

Spring profile bean wiring (in a new `@Configuration BYOKConfig`):
```java
@Bean("byokKeyEnvelopeService")
public KeyEnvelopeService byokKeyEnvelopeService(@Value("${LLM_BYOK_MASTER_KEY_B64:}") String key) {
    return new KeyEnvelopeService(key);
}
```

(Requires extracting the env-var name from `KeyEnvelopeService`'s current `@Value` to a constructor arg — small refactor.)

### E2E Tests

New file: `e2e/src/specs/byok.spec.ts` covering:
- AC-1: save key → assert GET response has no `apiKey` field
- AC-3: test-connection happy path against a mock OpenAI URL
- AC-3: test-connection failure (invalid key)
- AC-4 + AC-5: with BYOK active, send 3 chats, assert coin balance unchanged
- AC-6: switch back to platform default, send 1 chat, assert coin balance decremented
- AC-7: tenant isolation — user A cannot GET user B's BYOK (test via two-account fixture)

---

## Data Model Detail

### `user_llm_config` row lifecycle

1. **Create:** `PUT /api/v1/ai-settings/byok/me` with `{provider, model, apiKey}`. Service computes `iv = SecureRandom 12B`, calls `byokKeyEnvelopeService.wrap(plaintext, aad = ("byok:"+userId).getBytes(UTF_8))`, persists. `last_test_status = NULL` initially.
2. **Update (provider/model only):** same endpoint with `apiKey: null`. Encrypted key + iv preserved; updated_at refreshed.
3. **Update (rotate key):** same endpoint with `apiKey: <new>`. New IV generated. AAD unchanged (same userId).
4. **Test:** `POST /api/v1/ai-settings/byok/test` runs the probe. On success → updates `last_test_status='OK', last_test_at=now(), last_test_error=null`. On failure → updates `last_test_status='FAILED', last_test_error=<code>`. (Even though the endpoint is "test, don't persist," updating the test-status fields IS a write — but only to that user's row, only to those three fields, never to the encrypted_api_key.)
5. **Implicit test on routed call failure:** if `LlmRouterService.completeForUser` calls BYOK and the provider returns 401/403, the service updates `last_test_status='FAILED'` so the user sees the warning banner on next page load.
6. **Delete:** `DELETE /api/v1/ai-settings/byok/me` → row removed → user reverts to platform default on next call.

### AAD construction

`aad = ("byok:" + userId).getBytes(StandardCharsets.UTF_8)`

This ties each ciphertext to its `user_id`. A malicious DBA cannot copy user 17's encrypted_api_key into user 22's row — the GCM unwrap would fail with auth-tag mismatch on row read. Same defense pattern KeyEnvelopeService already documents for the JWK kid binding.

### Provider catalog

Initial v1 catalog (hardcoded, no DB table; extend later if needed):

| Provider key | Display name | Default model | Endpoint shape | API key header |
|---|---|---|---|---|
| `openai` | OpenAI | `gpt-4o-mini` | `https://api.openai.com/v1/chat/completions` | `Authorization: Bearer <key>` |
| `claude` | Anthropic Claude | `claude-3-5-sonnet-20240620` | `https://api.anthropic.com/v1/messages` | `x-api-key: <key>` |
| `gemini` | Google Gemini | `gemini-1.5-flash` | `https://generativelanguage.googleapis.com/v1beta/...` | `?key=<key>` query param |
| `custom-openai` | Custom OpenAI-compatible | (user-supplied) | (`custom_base_url`)`/chat/completions` | `Authorization: Bearer <key>` |

Each provider's request shape is already implemented in the existing `*LlmClient` classes. The BYOK flow reuses those clients via the bootstrapper, just with per-call config.

---

## Success Metrics

- **% of active users with BYOK enabled** at +30d post-launch. Target: ≥10% of paying-tier users (people who would otherwise hit coin limits).
- **Platform LLM token spend per active user / month** — should DROP for the BYOK-enabled cohort to ~0 (only embeddings + RAG routing remain platform-side).
- **`last_test_status='FAILED'` rate** — should be <5% steady-state. Higher means the test-connection UX is failing or providers are flapping.
- **Cross-tenant 403 false positives in audit** — should be 0. Anything >0 = bug.
- **Mean latency overhead per BYOK call vs. platform call** — target <50ms p95 (one extra DB read for config + decrypt). If >100ms, cache decrypted clients per-userId for the request scope.

---

## Out of Scope

- BYOK for **embeddings**.
- BYOK for **public visitor chat** (visitor has no user account).
- BYOK at **company / tenant level** (one key shared across all users in a tenant).
- BYOK **per-feature** (e.g., "use BYOK for chat but platform for exports").
- **Master-key rotation** procedure for `LLM_BYOK_MASTER_KEY_B64` (re-encrypt every row).
- **Stripe** discount / billing integration for BYOK users (e.g., "20% off subscription if you bring your key"). Out of scope.
- **Provider catalog as a DB table** with admin CRUD. Hardcoded provider keys are fine for v1.
- **OAuth-style provider auth** (e.g., user OAuths into OpenAI instead of pasting a key). Out of scope.
- **Streaming responses** when BYOK uses a provider that supports streaming. Same shape as today (no streaming) for v1.
- **BYOK quota enforcement** (rate-limit BYOK calls platform-side). The user's provider already rate-limits them; platform doesn't double-throttle.

---

## Risks

### R-1 — Master key loss = every saved BYOK key is unrecoverable
If `LLM_BYOK_MASTER_KEY_B64` is deleted/rotated without re-encrypting rows, every user's stored key becomes garbage and every chat for those users 503s. **Mitigation:** master key backed up to 1Password the day it's generated; never schedule-rotated; documented in deploy runbook. Same blast radius as `OAUTH2_JWK_MASTER_KEY_B64` — we accept the same single-point-of-failure shape per ADR-003 precedent.

### R-2 — User pastes key into "Test connection" when "Save" is disabled and we leak it via logs
The probe endpoint logs the request shape for debugging. If the JSON body is logged, the plaintext key leaks into logs. **Mitigation:** custom `@JsonIgnore` on the request DTO's `apiKey` field for any `toString()` / log-formatting path; explicit `MDC` redaction in the controller's request logging interceptor; integration test that asserts `apiKey` substring does not appear in captured log output.

### R-3 — User saves a key with provider X, then the provider revokes/rotates it silently → all their chats start failing with no clear indicator
**Mitigation:** AC-9. Bad-config → clean 503 with actionable error message + UI banner driven by `last_test_status`.

### R-4 — Default provider fallback hides BYOK failures and surprise-bills the platform
If we silently fall back to platform proxy on BYOK failure, the user keeps chatting and the platform pays. **Mitigation:** EXPLICITLY no-fallback (AC-9). Failed BYOK call returns 503; user sees error and fixes their key. Platform never silently absorbs the cost.

### R-5 — Provider spec drift between BYOK provider key catalog and reality
We hardcode `claude-3-5-sonnet-20240620` as default. Anthropic deprecates it. Users start failing. **Mitigation:** model is **user-editable** as text — the default is just a placeholder. Users typing their own current model is the workaround.

### R-6 — Coin-bypass abuse pattern
A user with BYOK gets free unlimited chat, AND we lose the implicit rate-limit that the coin model gave us. Spam flood becomes possible. **Mitigation:** existing `enforceRateLimit` in `ChatService` (per-minute, per-session) still applies regardless of BYOK. Adding a per-user-per-day soft cap on BYOK calls (e.g., 1000/day) is a future hardening item if abuse appears — not in v1.

### R-7 — Cross-tenant DB peek via SQL injection in some unrelated endpoint
If a SQLi exists elsewhere in the app, the `encrypted_api_key` is exposed but USELESS without the master key. **Mitigation:** that's the whole point of envelope encryption. The risk reduces to "leak master key from `.env`" — same risk as the JWK master key; same blast radius shape.

### R-8 — Multi-tenant gate regression on cross-user reads
A bug in `UserLlmConfigController.getMine()` could 200 with someone else's row. **Mitigation:** AC-7 + integration test `UserLlmConfigTenantIsolationTest` running on every CI build, parallel to spec 015's `PublicApiTenantIsolationTest`.

---

## Open Questions for Fernando

1. **Q1 — Public profile chat behavior:** Public visitor chat (`POST /api/profiles/{slug}/chat`) is by an unauthenticated visitor. The chat consumes the **profile owner's** tenant settings + coin wallet today. If the profile owner has BYOK, should public visitor chats route through their BYOK (saving the platform money but spending the owner's API budget against random visitors), or should public visitor chat ALWAYS use platform proxy + coin wallet (BYOK-blind for public surfaces)?
   - **Spec writer's lean:** ALWAYS platform for public surfaces. BYOK is for "my own usage" not "anyone visiting my profile spends my key."
   - **Decision needed before im-dev starts.**

2. **Q2 — Provider catalog scope v1:** Ship `{openai, claude, gemini, custom-openai}` (4 options) OR ship only `{openai, custom-openai}` for v1 and add Claude+Gemini in v1.43.0?
   - **Spec writer's lean:** ship 4 — Claude and Gemini have different request shapes but reuse existing `ClaudeLlmClient` / `GeminiLlmClient` code paths. Marginal cost of adding them: 1-2 days.
   - **Decision needed.**

3. **Q3 — Test-connection cost passthrough:** The `POST /api/v1/ai-settings/byok/test` endpoint sends a real 1-token request to the provider — costs the user fractions of a cent per click but is DISTINCT from "saved usage." Do we rate-limit this endpoint per user (e.g., 10 tests / hour) to prevent accidental spam from a stuck UI?
   - **Spec writer's lean:** yes, 10/hour soft cap + 30/day hard cap, returns 429 RFC 7807 above that. Not because it costs us anything (BYOK call → user pays), but to protect against UI-bug spam.
   - **Decision needed.**

4. **Q4 — Granularity for coin-bypass:** Do BYOK users still get tracked for free-tier counters even though they're not debited? If they bounce off BYOK back to platform default mid-month, do they retain their unused free-tier quota or did the BYOK calls implicitly burn it?
   - **Spec writer's lean:** BYOK calls do NOT touch `free_tier_usage` at all (the counter is for platform-paid usage). Going back to platform default starts from whatever counter state existed before BYOK was activated, advanced by however many calendar days passed.
   - **Decision needed — affects acceptance criteria AC-5.**

5. **Q5 — BYOK config visibility to platform admin:** Should the platform admin (`/api/admin/...` routes) be able to see "user 17 has BYOK provider=openai model=gpt-4o-mini" for support / debugging purposes? Provider+model+`hasApiKey: true` ONLY — never the key itself.
   - **Spec writer's lean:** yes, ship a `GET /api/admin/byok` paginated list endpoint behind `ROLE_ADMIN`. Useful for "support says my chat is broken" diagnostics. Excluded from this spec's primary scope but easy to add — flag for inclusion?
   - **Decision needed.**

---

## References

- `.specify/memory/constitution.md` — Principles 1, 4, 5, 7, 8, 9, 10, 11.
- `.specify/memory/tech-context.md` — current LLM provider stack (OpenAI/Claude/Gemini/Ollama via `LlmClient` interface, claude-proxy default).
- `AGENTS.md` (this repo) — multi-tenant defense in depth, soft-auth probe (not relevant here, BYOK is authenticated-only), `@Transactional` boundary.
- `specs/015-public-apis-oauth2/adr-003-jwk-rotation.md` — encryption-at-rest pattern (AES-256-GCM, 12-byte IV, AAD binding) reused for BYOK (see ADR-004 in this folder).
- `specs/015-public-apis-oauth2/spec.md` — reference for spec format.
- `backend/src/main/java/com/interviewme/security/jwk/KeyEnvelopeService.java` — encryption helper to reuse (with separate master key qualifier).
- `ai-chat/src/main/java/com/interviewme/aichat/service/LlmRouterService.java` — extension point for `completeForUser(...)`.
- `backend/src/main/java/com/interviewme/service/ChatService.java` lines 80-199 — coin-debit branch that BYOK short-circuits.
- `backend/src/main/java/com/interviewme/service/TenantSettingsService.java` — existing tenant-level provider/model override (preserved, not replaced — BYOK is an additional layer, not a replacement).
- `frontend/src/pages/SettingsPage.tsx` Tab 2 (lines 247-330) — existing AI Settings UI to extend.
- `frontend/src/api/settingsApi.ts` — existing API client to extend with BYOK calls.
- NIST SP 800-38D — AES-GCM construction (same source ADR-003 cites).

---

## Wave plan

### Wave 24 (this spec — v1.42.0)
- DB migration `user_llm_config` + `chat_message.llm_source` column
- Backend BYOK package (entity, service, controller)
- `KeyEnvelopeService` refactor to support qualifier-based dual-master-key wiring
- `LlmRouterService.completeForUser(...)` extension
- `ChatService` BYOK branch (coin-bypass, audit-tag)
- `JobFitChatService`, `ApplicationChatService`, `JobPostingAiService`, exports — same one-line BYOK branch
- Frontend AI Settings tab extended with BYOK form + test button
- i18n keys
- E2E `byok.spec.ts`
- Integration test `UserLlmConfigTenantIsolationTest`

### Wave 25 (deferred from this spec)
- Per-tenant shared BYOK (company key)
- BYOK quota / rate-limit enforcement if abuse signal appears
- Master-key rotation runbook
- Streaming responses for BYOK providers that support it
- BYOK for embeddings if cost pain emerges

---

**Next handoff:** Fernando answers Q1-Q5, then dispatch `im-planner` to produce `plan.md` (covering implementation steps, ordering, test strategy) followed by `im-task-decomposer` for `tasks.md`. Implementation lands as v1.42.0.
