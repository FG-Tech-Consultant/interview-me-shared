# Spec 048 — LLM Provider Routing Resilience + Credit-Quota Incident UX

**Status:** In implementation (overnight run 2026-08-13)
**Trigger incident:** SouJava presentation 2026-08-13 ~00:29 UTC — visitor spike on
`fhgomes` public profile chat exhausted the free tier (50/50) with wallet at 0 coins.
Visitors got opaque errors; test-mode streaming showed raw `stream failed`. The LLM
provider itself (claude-proxy) never failed — 26/26 calls succeeded.

## Goals

1. **Provider error hardening** — every LLM provider error (quota/429, 5xx, auth,
   timeout) is classified, never leaks internals to the end user, and returns a
   friendly "can't process right now" message.
2. **Admin email alerts** — quota/auth failures alert immediately; other errors alert
   after N repeated failures in a window. Cooldown prevents spam.
3. **Configurable load balancing** — when enabled, requests split across provider 1
   (main) and provider 2 (fallback) by weight.
4. **Cross-provider failover** — if the selected provider fails, try the next
   candidate; each provider tried at most once per request (no loops). Works both
   directions (1→2 and 2→1).
5. **API-token / extra providers** — generic mechanism to register additional
   OpenAI-compatible providers via config (codex proxy today; any direct-API
   endpoint tomorrow). Direct Claude API + Gemini API already activate when their
   `api-key` is set. All prepared, activated later via env.
6. **Credit-quota incident UX** — when the profile owner's credits run out:
   - Visitor sees a specific message: "we can't process right now, {owner} has been
     notified — want to leave your contact for a conversation?" + contact capture.
   - Email to admin AND to the profile owner (candidate/company) whose credits ran out.
7. **Test-mode stream errors** — SSE error events carry specific codes
   (`quota_exhausted`, `rate_limited`, `llm_unavailable`) instead of only
   `stream_failed`; frontend translates codes via i18n.

## User stories

- As a visitor during a talk, when the owner's credits run out I see a polite,
  specific message and can leave my contact instead of hitting a dead end.
- As the platform admin, I get ONE email (not 50) when providers or credits fail.
- As the profile owner, I'm emailed when my credits run out while visitors are active.
- As the operator, I can flip env vars to enable LB/failover and add providers
  without a rebuild.

## Acceptance criteria

- AC1: With routing enabled and provider 1 down, chat answers arrive via provider 2
  (and vice versa); a request never tries the same provider twice.
- AC2: With LB enabled and weights 70/30, calls distribute approximately accordingly.
- AC3: Provider errors surface to users only as the existing friendly 503/fallback;
  raw provider messages appear only in server logs.
- AC4: Quota (coins) exhaustion on public chat returns code `CHAT_QUOTA_EXCEEDED`
  (blocking) / `quota_exhausted` (SSE) and the frontend shows the incident message
  with a working leave-contact form (owner gets notification + email).
- AC5: Admin alert emails fire with cooldown; repeated 5xx within window triggers one alert.
- AC6: RAG sub-stages with explicit provider override (e.g. ollama rerank) keep their
  provider — no accidental failover of cheap internal calls to paid providers.
- AC7: BYOK path untouched.

## Out of scope

- Per-tenant free-tier limits (global env-tunable only).
- Persisting visitor contact as a first-class lead entity (email + in-app
  notification for now; leads table reuse is job-scoped).
- Streaming token-by-token responses.
