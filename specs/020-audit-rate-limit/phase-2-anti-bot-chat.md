# Phase 2 — Anti-Bot Chat Multi-Layer Protection (PM #7)

**Parent spec:** `specs/020-audit-rate-limit/spec.md`
**Status:** Layers 2 + 3 implemented (in worktree, NOT versioned/deployed)
**Created:** 2026-05-06
**Source:** PM feedback memory `project_pm-feedback-2026-05-06.md` item #7 — *"evitar bots de ficarem fazendo massivamente aplicações ou scraping dos candidatos e gastando tokens de chats."*

## Goal

Defend public job-fit / application chat surface (`POST /api/public/jobs/{slug}/chat`, `POST /api/public/jobs/{slug}/apply/chat`, `POST /api/public/jobs/{slug}/apply/linkedin`, `POST /api/public/chat/{slug}/messages`) and the OAuth2 public API (`/api/public/v1/**`) against bot scraping + token-burn attacks.

## Layered design

| Layer | Mechanism | Status (this worktree) |
|---|---|---|
| **1** | Frontend Turnstile gate before chat-init | **Deferred** — Turnstile widget already lives on `/api/auth/register` (PM #6). Same token can be reused; SPA wiring is a follow-up. |
| **2** | Backend in-memory IP rate-limit (Bucket4j 8.x) on token-burning endpoints | **Implemented** |
| **3** | Per-session token cap with rolling 24h window | **Implemented** |
| **4** | Server-side Turnstile verification at chat-init | **Deferred** — pairs with Layer 1; spec-only in this pass. |
| **5** | Anomaly / heuristic detection (e.g. fingerprint clustering, abnormal ngram patterns) | **Deferred to Wave 40+** |

Defense in depth: any single layer is bypassable; together they raise the cost of bot scraping above the value of the data being scraped.

## Layer 2 — Backend rate-limit (implemented)

### Bucket4j 8.x — in-memory

- New module dep on `:backend`: `com.bucket4j:bucket4j-core:8.10.1`
- `RateLimitBucketResolver` caches Bucket instances in a Caffeine cache (max 20k, TTL 5 min). Key = `(tenantId|"anon"):ip:authState`.
- `IpRateLimitFilter` is a `OncePerRequestFilter` registered in BOTH security chains:
  - **Order(1)** — `/api/public/v1/**` (OAuth2-protected); sits between `OAuth2TenantContextFilter` and `Oauth2AuditFilter` so the audit row sees 429s.
  - **Order(2)** — covers unauthenticated `/api/public/jobs/**` POSTs (the chat surface) and `/api/public/chat/**`. The filter uses URI-prefix matching in `shouldNotFilter()` so it's safe to register on the broad chain.
- GET on `/api/public/jobs/{slug}` (the cached job-snapshot read) is intentionally NOT rate-limited (SEO crawlers + the public job page itself).
- Header contract on every gated response: `X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-RateLimit-Reset` (epoch seconds).
- 429 body: JSON `{ status, error, code: "rate_limited", message, retryAfter }` with `Retry-After` header.
- Fail-open: any unexpected exception inside the filter logs at WARN and lets the request through (per spec 020 R-5).

### Configuration

```yaml
interviewme:
  rate-limit:
    enabled: ${INTERVIEWME_RATE_LIMIT_ENABLED:true}
    chat-tokens-per-minute: ${INTERVIEWME_RATE_LIMIT_CHAT_RPM:30}             # anonymous default
    chat-tokens-per-minute-authed: ${INTERVIEWME_RATE_LIMIT_CHAT_RPM_AUTHED:120} # authed default
    redis-fallback: ${INTERVIEWME_RATE_LIMIT_REDIS_FALLBACK:false}
```

### Per-tenant overrides

- New table `api_rate_limit_config (tenant_id PK, tokens_per_minute, tokens_per_minute_authed, created_at, updated_at)`.
- v1 admin path: direct SQL via DBA. The richer admin REST surface sketched in the parent spec (`PATCH /api/admin/api-rate-limit/{tenantId}`) ships in a follow-up wave once paying customers materialize. Liquibase migration: `20260506223600-create-api-rate-limit-config.xml`.
- NULL columns fall through to platform defaults — partial overrides are supported (e.g. bump only the authed cap).

### Redis cutover trigger

In-memory only in v1. Switch to `bucket4j-redis` ProxyManager when **either**:

1. A 2nd app replica is deployed (per-replica buckets become double-counted)
2. A single tenant sustains > 50 RPS for 10 minutes

Code surface for the swap is small: only the `Bucket.builder()` call inside `RateLimitBucketResolver.buildBucket` flips to a `proxyManager.builder()`. No filter changes.

## Layer 3 — Per-session token cap (implemented)

### Schema (`20260506223700-add-chat-session-token-cap.xml`)

Adds three columns to `chat_session`:

| Column | Type | Purpose |
|---|---|---|
| `tokens_consumed` | INTEGER NOT NULL DEFAULT 0 | Running total since `tokens_window_start` |
| `tokens_cap` | INTEGER NULL | Per-session override; NULL = use platform default |
| `tokens_window_start` | TIMESTAMPTZ NULL | Start of the current 24h rolling window |

### Enforcement

`ChatSessionTokenCapService` in `ai-chat`:

- `enforceBefore(session)` — called BEFORE the LLM round-trip. Rolls over the window if elapsed; throws `ChatSessionTokenCapExceededException` (mapped to 429 + `code: "chat_token_cap_exceeded"`) when consumed >= cap.
- `recordAfter(session, tokensUsed)` — called AFTER the LLM returns; increments the running total. Caller persists the session.

Wired into `JobFitChatService.chatInternal` and `ApplicationChatService.chat`.

### Configuration

```yaml
ai:
  chat:
    session-token-cap: ${AI_CHAT_SESSION_TOKEN_CAP:10000}
    session-token-window-hours: ${AI_CHAT_SESSION_TOKEN_WINDOW_HOURS:24}
```

## Tests

| Class | Type | Focus |
|---|---|---|
| `RateLimitBucketResolverTest` | Unit | Cache key uniqueness, override beats default, repo-failure fallback |
| `IpRateLimitFilterTest` | Unit (MockMvc not needed) | shouldNotFilter scope, headers, 429 + Retry-After, IP isolation, X-Forwarded-For |
| `ChatSessionTokenCapServiceTest` | Unit | enforceBefore at/over/under cap, window rollover, per-session override |
| `ApiRateLimitConfigIntegrationTest` | Testcontainers | Override row persistence + resolver lookup against real Postgres |

Existing `Oauth2AuditLogIntegrationTest` re-run clean — the new filter wiring does not regress the Phase 1 audit pipeline.

## Out of scope tonight (deferred)

- Frontend Turnstile gate at chat-init (Layer 1 + 4)
- `PATCH /api/admin/api-rate-limit/{tenantId}` REST surface (parent spec)
- Anomaly detection / heuristics (Layer 5)
- Redis-backed bucket store (cutover trigger documented above)
- E2E Playwright test for the 429 behavior (worktree branch only — no DEV deploy)

## Files added / changed

### New
- `src/backend/src/main/java/com/interviewme/ratelimit/RateLimitConfigProperties.java`
- `src/backend/src/main/java/com/interviewme/ratelimit/ApiRateLimitConfig.java`
- `src/backend/src/main/java/com/interviewme/ratelimit/ApiRateLimitConfigRepository.java`
- `src/backend/src/main/java/com/interviewme/ratelimit/RateLimitBucketResolver.java`
- `src/backend/src/main/java/com/interviewme/ratelimit/IpRateLimitFilter.java`
- `src/ai-chat/src/main/java/com/interviewme/aichat/exception/ChatSessionTokenCapExceededException.java`
- `src/ai-chat/src/main/java/com/interviewme/aichat/service/ChatSessionTokenCapService.java`
- `src/sboot/src/main/resources/db/changelog/20260506223600-create-api-rate-limit-config.xml`
- `src/sboot/src/main/resources/db/changelog/20260506223700-add-chat-session-token-cap.xml`
- Tests: `RateLimitBucketResolverTest`, `IpRateLimitFilterTest`, `ChatSessionTokenCapServiceTest`, `ApiRateLimitConfigIntegrationTest`

### Modified
- `src/backend/build.gradle.kts` — added Bucket4j dep
- `src/sboot/src/main/java/com/interviewme/config/SecurityConfig.java` — wired filter into both chains
- `src/sboot/src/main/java/com/interviewme/config/GlobalExceptionHandler.java` — 429 mapping for `ChatSessionTokenCapExceededException`
- `src/sboot/src/main/resources/application.yml` — `interviewme.rate-limit.*` + `ai.chat.session-token-cap` keys
- `src/sboot/src/main/resources/db/changelog/db.changelog-master.yaml` — registered the two new migrations
- `src/ai-chat/src/main/java/com/interviewme/aichat/model/ChatSession.java` — three new persistent fields
- `src/ai-chat/src/main/java/com/interviewme/aichat/config/AiProperties.java` — `sessionTokenCap` + `sessionTokenWindowHours`
- `src/backend/src/main/java/com/interviewme/service/JobFitChatService.java` — cap enforcement + recording
- `src/backend/src/main/java/com/interviewme/service/ApplicationChatService.java` — cap enforcement + recording
