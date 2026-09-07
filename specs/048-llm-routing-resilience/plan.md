# Plan 048 — LLM Routing Resilience

## Architecture decisions

- **Routing lives in `ai-chat`** (LlmRouterService + new collaborators). Email lives
  in `backend` (EmailNotificationService). They communicate via Spring
  ApplicationEvents to avoid a module cycle: `ai-chat` publishes
  `LlmProviderFailureEvent`; `backend` listens and emails.
- **Failover applies only when `providerOverride == null`** (the main answer path).
  Explicit overrides (ollama rerank, test-mode strategy pins) keep single-provider
  semantics (AC6).
- **Concurrency-gate timeout is terminal** — it is capacity, not provider failure;
  failing over would double the wait under load.
- **Extra providers** are OpenAI-compatible clients built from
  `ai.extra-providers.<name>` config at startup by `LlmClientRegistry`, merged with
  the Spring-discovered `Map<String, LlmClient>` beans. No dynamic bean registration.
- **No DB migration** — visitor contact uses existing `Notification` + owner email.

## Components

| Component | Module | Purpose |
|---|---|---|
| `AiProperties.RoutingConfig` + `ExtraProviderConfig` | ai-chat | config surface |
| `OpenAiCompatibleLlmClient` | ai-chat | parameterized client (name, baseUrl, apiKey, model) |
| `LlmClientRegistry` | ai-chat | merged provider map (Spring beans + extra providers) |
| `LlmErrorClassifier` (+ `LlmErrorCategory`) | ai-chat | 429→RATE_LIMIT_QUOTA, 401/403→AUTH, 5xx→SERVER, IO→TIMEOUT, else CLIENT/UNKNOWN |
| `LlmProviderFailureEvent` | ai-chat | published on each provider failure + terminal all-failed |
| `LlmRouterService` (modified) | ai-chat | candidate selection, weighted RR, single-pass failover |
| `LlmFailureAlertListener` | backend | window/threshold/cooldown → admin email |
| `ChatCreditsExhaustedEvent` + listener | backend | admin + owner email, per-tenant cooldown |
| `EmailNotificationService.sendAdminAlert` | backend | plain admin mail, `notification.email.admin-to` |
| `PublicChatController` (modified) | backend | typed SSE error codes |
| `PublicProfileController` `POST /{slug}/contact-request` | backend | anonymous visitor contact capture (validated, notification + email to owner) |
| `useChat` / `ChatPanel` / i18n (modified) | frontend | code→i18n mapping, quota incident message + inline contact form |

## Config (all env-overridable, defaults preserve current behavior)

```yaml
ai:
  routing:
    enabled: ${AI_ROUTING_ENABLED:false}
    providers: ${AI_ROUTING_PROVIDERS:openai}        # ordered CSV
    load-balancing-enabled: ${AI_LB_ENABLED:false}
    weights: ${AI_LB_WEIGHTS:}                       # CSV ints aligned to providers
    failover-enabled: ${AI_FAILOVER_ENABLED:true}
  extra-providers:
    codex:
      base-url: ${CODEX_BASE_URL:}                   # empty → not registered
      api-key: ${CODEX_API_KEY:not-needed}
      chat-model: ${CODEX_CHAT_MODEL:gpt-5.1-codex-mini}
notification:
  email:
    admin-to: ${ALERT_ADMIN_EMAIL:}                  # empty → falls back to `from`
alerts:
  llm:
    failure-threshold: ${AI_ALERT_FAILURE_THRESHOLD:3}
    window-minutes: ${AI_ALERT_WINDOW_MINUTES:5}
    cooldown-minutes: ${AI_ALERT_COOLDOWN_MINUTES:30}
billing:
  free-tier:
    chat-messages-per-month: ${BILLING_FREE_CHAT_PER_MONTH:50}
```

## Rollout

1. DEV: `AI_ROUTING_ENABLED=true`, providers `openai,codex`, failover on, LB off;
   `CODEX_BASE_URL=http://host.docker.internal:3458/v1`.
2. Smoke + targeted E2E on DEV.
3. PROD: same failover-only setup (LB stays off until Fernando opts in).
