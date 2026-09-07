# Spec 049 — LLM Telemetry & Cost Analytics

**Status:** Draft → Implementing
**Target version:** v1.89.0 (MINOR — new feature)
**Owner:** Fernando Gomes
**Created:** 2026-08-18

---

## 1. Problem

Fernando runs regular measurements and audits of the platform's AI behaviour, but today
the numbers have to be reconstructed by hand from two partial sources:

| Source | Covers | Missing |
|---|---|---|
| `llm_usage_event` (Wave 39) | **every** LLM call: tenant, user, source, provider, model, request kind, input/output/total tokens, latency | **no USD cost**, **no conversation correlation** — cannot answer "how much did *one interview* cost" |
| `rag_audit` (Spec 043) | public-profile chat only: session id, question, cost estimate | only ONE of ~10 request kinds; not a platform-wide ledger |

So the questions that actually matter are unanswerable today:

- How many tokens does a **whole conversation / interview** consume, on average?
- How many **questions** does an average interview have?
- Tokens **per interview** and **per question** — input vs output split?
- What does an average interview **cost**? The **most expensive** one? The **cheapest**?
- Average **cost per question**?
- Which **request kind** / **model** / **provider** eats the budget?
- How does all of this **trend over time**?

And there is no admin surface to see any of it.

## 2. Goals

1. Make `llm_usage_event` a **complete telemetry ledger**: every row carries an estimated
   USD cost snapshot and, when the call belongs to a conversation, the conversation id +
   turn index.
2. Ship a **conversation-level analytics API** that computes per-interview and per-question
   token/cost statistics (avg / median / p95 / min / max) directly in SQL.
3. Ship an **admin dashboard** that visualises all of it, with period + scope + kind + model
   filters, drill-down into a single conversation, and CSV export for offline auditing.
4. Emit standard **runtime metrics** so the same data is scrapeable by ordinary
   observability tooling, without adding new infrastructure.

## 3. Non-goals

- Real (invoiced) cost. Production runs through a Max-subscription proxy whose marginal
  cost is ~0; every figure in this feature is an **estimate at configured list prices** and
  must be labelled as such in the UI.
- Replacing `rag_audit` (Spec 043). That console stays — it answers *retrieval quality*
  questions; this feature answers *consumption and cost* questions.
- Per-user billing enforcement. The BYOK monthly cap already exists and is untouched.
- A new time-series database, external SaaS tracer, or streaming pipeline.

## 4. Framework decision (build vs. adopt)

The request was explicitly "use good, community-accepted frameworks if they exist; otherwise
build our own". Assessment:

| Candidate | Verdict |
|---|---|
| **Langfuse / Helicone / OpenLLMetry / Phoenix** | ❌ Adopt-cost outweighs benefit. All are LLM-observability *products* that need a new service + datastore + network egress. They also assume a provider SDK they can wrap; our calls go through a self-hosted OpenAI-compatible proxy behind a custom `LlmRouterService` with BYOK/failover semantics they don't model. And the analytics we need (per-`chat_session` cost distributions joined to our own tenancy model) is a **SQL** question against data we already own. |
| **OpenTelemetry GenAI semantic conventions** | ✅ **Adopt the naming, not the collector.** The `gen_ai.*` attribute vocabulary (`gen_ai.client.token.usage`, `gen_ai.token.type=input\|output`, `gen_ai.request.model`, `gen_ai.operation.name`) is the de-facto community standard. Emitting our meters under those names costs nothing and makes the data portable to any OTel-compatible backend later. |
| **Micrometer** | ✅ **Adopt.** Already on the classpath via `spring-boot-starter-actuator`; it is Spring Boot's native metrics facade and exports to Prometheus/OTLP with a config line. Used for live counters/timers. |
| **Analytical store** | ✅ **Build our own** on Postgres. `llm_usage_event` is already the right table; it only needs cost + session columns and indexes. Percentiles come from `percentile_cont`, which Postgres does natively. |

**Decision:** extend the existing Postgres ledger for analytics, adopt Micrometer for live
metrics, and name every meter per the OTel GenAI semantic conventions. No new infrastructure.

## 5. Definitions (so the numbers are unambiguous)

| Term | Definition in this system |
|---|---|
| **Conversation / interview** | One `chat_session` row (`PROFILE`, `JOB`, or `VISITOR_PROFILE` kind). This is the unit a visitor experiences as "an interview with the candidate". |
| **Question / turn** | One user message that produced an answer. Counted as the number of **distinct `turn_index`** values among a session's usage events. Robust to a single turn firing several LLM calls (HyDE rewrite, rerank, answer). |
| **Event** | One LLM completion = one `llm_usage_event` row. A turn may contain several. |
| **Estimated cost** | `input_tokens × input_price/1M + output_tokens × output_price/1M`, priced by `LlmPricingService` from `interviewme.ai.pricing` **at write time** and snapshotted onto the row, so historical figures never shift when the price table is edited. |
| **Unpriced event** | Model had no pricing entry. Tokens count; cost contributes 0 and the event is counted separately so the dashboard can warn that totals understate reality. |

## 6. User stories

**US-1 — Platform consumption at a glance (admin)**
As an admin I open `/admin/telemetry` and see, for a chosen period: total events, conversations,
input/output/total tokens, estimated cost, average latency, and a warning if any events were
unpriced.

**US-2 — Cost per interview**
As an admin I see average, median, p95, min and max **tokens per conversation** and
**estimated cost per conversation**, plus the average number of questions per conversation.

**US-3 — Cost per question**
As an admin I see average tokens per question and average estimated cost per question,
with the input/output split, so I can reason about prompt-size regressions.

**US-4 — Extremes**
As an admin I see the **most expensive** and **cheapest** conversation in the period, each
linking to a drill-down showing every turn and every LLM call in it.

**US-5 — Breakdowns**
As an admin I see consumption and cost broken down by **request kind**, **model**,
**provider**, **source** (PLATFORM_PROXY / BYOK), and **session kind**, sorted by cost.

**US-6 — Trend**
As an admin I see a daily time series of tokens and estimated cost over the period.

**US-7 — Offline audit**
As an admin I export the period's conversation-level rollup as CSV.

**US-8 — Platform-wide view**
As the platform owner I can switch scope from "my tenant" to "platform" and see the same
report aggregated across all tenants.

**US-9 — Historical backfill**
As an admin I can trigger a one-off recompute so pre-existing `llm_usage_event` rows get a
cost estimate, making historical audits comparable.

**US-10 — Machine-readable metrics**
As an operator I can scrape live token/cost/latency counters from the actuator metrics
endpoint under standard `gen_ai.*` names.

## 7. Acceptance criteria

- **AC-1** Every new `llm_usage_event` row written after deploy carries `est_input_cost`,
  `est_output_cost`, `est_total_cost`, `pricing_model`, `priced`.
- **AC-2** Every LLM call made inside a chat turn (public profile chat, job-fit chat,
  application chat) carries `chat_session_id`, `session_kind` and `turn_index`.
- **AC-3** Telemetry failure never fails the user request — cost/context enrichment is
  inside the existing swallow-and-warn boundary.
- **AC-4** `GET /api/admin/telemetry/llm/overview` returns totals, per-conversation stats,
  per-question stats, extremes, breakdowns and the daily series in one payload.
- **AC-5** All aggregation happens in SQL. No endpoint loads raw event rows to aggregate in
  Java (Constitution performance rule).
- **AC-6** Non-admin callers get 403; admins see only their tenant unless they belong to the
  configured platform tenant and explicitly request `scope=platform`.
- **AC-7** The admin page renders KPI cards, a daily chart, breakdown tables and a
  conversation drill-down, fully translated in `en` and `pt-BR`.
- **AC-8** Estimated-cost figures are visibly labelled as estimates at list prices.
- **AC-9** The backfill endpoint is idempotent and batched, and reports how many rows it
  priced.
- **AC-10** `GET /actuator/metrics/gen_ai.client.token.usage` exposes input/output token
  counters tagged by model and provider.
- **AC-11** E2E smoke covers: admin can load the telemetry page and the API returns a
  well-formed payload; a non-admin is refused.

## 8. Surface area

**Backend (`src/`)**
- Migration: alter `llm_usage_event` (+6 columns, +4 indexes).
- `ai-chat`: `LlmUsageContext` (turn-scoped holder), cost enrichment + Micrometer meters in
  `LlmUsageTrackingService`, `LlmTelemetryRepository` (native aggregate queries),
  `LlmTelemetryService`, telemetry DTOs.
- `backend`: `TelemetryAdminController` (`/api/admin/telemetry/llm/**`), turn-scope wiring in
  `ChatService`, `JobFitChatService`, `ApplicationChatService`.

**Frontend (`src/frontend/`)**
- `pages/admin/TelemetryPage.tsx`, `api/telemetryApi.ts`, route + admin nav entry,
  `locales/{en,pt-BR}/admin.json` additions, `recharts` dependency.

**E2E (`e2e/`)**
- `pages/AdminTelemetryPage.ts`, `tests/admin-telemetry.spec.ts`.

## 9. Risks

| Risk | Mitigation |
|---|---|
| Proxy reports bogus token counts (known issue, see memory) | Dashboard labels the source; token figures are provider-reported verbatim, no silent recomputation. Unpriced/zero-token events are counted and surfaced. |
| Turn-scope holder leaking across requests | `AutoCloseable` scope with mandatory try-with-resources; holder cleared in `finally`; assertion covered by unit test. |
| Aggregations slow as the table grows | Four covering indexes added in the same migration; every query is period-bounded. |
| Cost table drift makes history inconsistent | Cost is snapshotted per row at write time; the price table is only consulted for new rows and explicit backfills. |

## 10. Out of scope / follow-ups

- Alerting thresholds on cost per tenant (natural Wave N+1).
- Prompt-cache token attribution (proxy does not report it).
- Per-tenant cost chargeback / invoicing.
