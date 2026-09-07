# Plan — Spec 049 LLM Telemetry & Cost Analytics

**Target version:** v1.89.0
**Modules touched:** `sboot` (migration), `ai-chat` (ledger + analytics), `backend` (controller + turn wiring), `frontend` (admin page), `e2e` (spec + POM)

---

## 1. Architecture

```
 chat turn (ChatService / JobFitChatService / ApplicationChatService)
   │
   ├─ LlmUsageContext.open(sessionId, sessionKind, turnIndex)   ← try-with-resources
   │     │
   │     └─ LlmRouterService.invoke(...)          [unchanged signature]
   │            └─ LlmUsageTrackingService.track(...)
   │                   ├─ LlmPricingService.estimate(model, in, out)   ← reuse Spec 043
   │                   ├─ LlmUsageContext.current()  → session/turn columns
   │                   ├─ Micrometer meters (gen_ai.* / OTel semconv naming)
   │                   └─ INSERT llm_usage_event  (REQUIRES_NEW, swallow-and-warn)
   │
   └─ finally → context cleared

 admin dashboard
   GET /api/admin/telemetry/llm/**  →  LlmTelemetryService  →  LlmTelemetryRepository
                                                                (native SQL, all
                                                                 aggregation in DB)
```

**Why a turn-scoped holder instead of new method parameters.** `LlmRouterService` exposes six
public overloads reached from ~15 call sites; threading two more parameters through all of
them would be a wide, risky diff for a telemetry concern. The codebase already establishes
this exact pattern for a cross-cutting LLM concern — `FakeLlmHolder` (Spec 037) is a
`ThreadLocal` read inside `invoke()`. `LlmUsageContext` mirrors it. All three chat services
call the router **synchronously inside the same method**, including the SSE streaming path
(`processMessageStreaming` → `doProcess`), so thread affinity holds. The holder is opened with
try-with-resources and always cleared in `finally`.

## 2. Data model

### 2.1 Migration — `20260818T-alter-llm-usage-event-telemetry.xml`

Alter `llm_usage_event` (idempotent per Constitution P15 — every changeset wrapped in
`<preConditions onFail="MARK_RAN"><not><columnExists|indexExists>`):

| Column | Type | Meaning |
|---|---|---|
| `chat_session_id` | BIGINT NULL | conversation this call belongs to; NULL for non-conversational kinds (job description generation, salary suggestion, …) |
| `session_kind` | VARCHAR(20) NULL | denormalised `PROFILE` / `JOB` / `VISITOR_PROFILE` — avoids a join on every rollup |
| `turn_index` | INT NULL | 1-based question number inside the conversation |
| `est_input_cost` | NUMERIC(14,8) | snapshot at write time |
| `est_output_cost` | NUMERIC(14,8) | snapshot at write time |
| `est_total_cost` | NUMERIC(14,8) | snapshot at write time |
| `pricing_model` | VARCHAR(100) NULL | which price-table key was matched |
| `priced` | BOOLEAN NOT NULL DEFAULT FALSE | false = model had no price entry (or legacy row) |

Indexes (all `IF NOT EXISTS`-guarded):
- `idx_llm_usage_tenant_created (tenant_id, created_at)`
- `idx_llm_usage_session (chat_session_id)` — partial `WHERE chat_session_id IS NOT NULL`
- `idx_llm_usage_model_created (model, created_at)`
- `idx_llm_usage_kind_created (request_kind, created_at)`

`<rollback>` drops each column and index.

No new table: the price catalog stays in `interviewme.ai.pricing` config (already the
source of truth for Spec 043) — a second, DB-backed catalog would fork the truth.

### 2.2 Entity

`LlmUsageEvent` gains the eight fields (BigDecimal for costs). `@PrePersist` defaults costs to
`ZERO` and `priced` to `false` so legacy/unpriced rows never NPE in SUM.

## 3. Write path

### 3.1 `LlmUsageContext` (`ai-chat/.../telemetry/LlmUsageContext.java`)

```java
public final class LlmUsageContext {
    public record Scope(Long chatSessionId, String sessionKind, Integer turnIndex) {}
    public static Scope current();
    public static Handle open(Long sessionId, String sessionKind, Integer turnIndex); // AutoCloseable
    public static void clear();
}
```
`Handle.close()` restores the **previous** scope (not blind-clear), so nesting is safe.

### 3.2 `LlmUsageTrackingService.track(...)`

Inside the existing try/catch (so nothing here can fail the user request):
1. `CostEstimate est = pricingService.estimate(model, in, out)` — reuse Spec 043 service.
2. Populate cost columns; `priced = !est.unpriced()`.
3. `Scope s = LlmUsageContext.current()` → populate `chat_session_id`, `session_kind`, `turn_index`.
4. Record Micrometer meters, then save.

### 3.3 Micrometer meters (OTel GenAI semantic conventions)

| Meter | Type | Tags |
|---|---|---|
| `gen_ai.client.token.usage` | Counter | `gen_ai.system`=provider, `gen_ai.request.model`=model, `gen_ai.token.type`=`input`\|`output`, `gen_ai.operation.name`=requestKind |
| `gen_ai.client.operation.duration` | Timer | `gen_ai.system`, `gen_ai.request.model`, `gen_ai.operation.name` |
| `gen_ai.client.cost.usd` | Counter (double) | `gen_ai.system`, `gen_ai.request.model` |

`MeterRegistry` is injected via `ObjectProvider` so the `ai-chat` module still works in unit
tests / any context without actuator. `ai-chat/build.gradle.kts` gains
`implementation("io.micrometer:micrometer-core")` (version from the Boot BOM).

### 3.4 Turn wiring

Add `long countBySessionIdAndRole(Long, ChatMessageRole)` to `ChatMessageRepository`.
In each of the three chat services, immediately after the USER message is saved:

```java
int turnIndex = (int) messageRepository.countBySessionIdAndRole(session.getId(), ChatMessageRole.USER);
try (var ignored = LlmUsageContext.open(session.getId(), session.getSessionKind(), turnIndex)) {
    ... existing router call + response handling ...
}
```

Scope covers the whole turn, so RAG-side LLM calls (HyDE rewrite, rerank) are attributed to
the same conversation and turn — which is exactly what "cost per question" must include.

## 4. Read path

### 4.1 `LlmTelemetryRepository` — native SQL, aggregation pushed to Postgres

All queries take `(:tenantId, :from, :to)` with `:tenantId` nullable for platform scope
(`(:tenantId IS NULL OR tenant_id = :tenantId)`), plus optional `:kind` / `:model` filters.

1. **`totals`** — `COUNT(*)`, `COUNT(DISTINCT chat_session_id)`, `SUM(input_tokens)`,
   `SUM(output_tokens)`, `SUM(total_tokens)`, `SUM(est_total_cost)`, `AVG(latency_ms)`,
   `SUM(CASE WHEN NOT priced THEN 1 ELSE 0 END)`.

2. **`conversationStats`** — CTE rolls events up per session, outer query takes the
   distribution:
   ```sql
   WITH s AS (
     SELECT chat_session_id,
            SUM(total_tokens)  AS tokens,
            SUM(input_tokens)  AS in_tokens,
            SUM(output_tokens) AS out_tokens,
            SUM(est_total_cost) AS cost,
            COUNT(DISTINCT COALESCE(turn_index, 1)) AS questions,
            COUNT(*) AS events
     FROM llm_usage_event
     WHERE chat_session_id IS NOT NULL AND <filters>
     GROUP BY chat_session_id)
   SELECT COUNT(*) AS conversations,
          AVG(tokens), MIN(tokens), MAX(tokens),
          PERCENTILE_CONT(0.5)  WITHIN GROUP (ORDER BY tokens) AS median_tokens,
          PERCENTILE_CONT(0.95) WITHIN GROUP (ORDER BY tokens) AS p95_tokens,
          AVG(in_tokens), AVG(out_tokens),
          AVG(cost), MIN(cost), MAX(cost),
          PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY cost) AS median_cost,
          AVG(questions), MAX(questions), AVG(events),
          SUM(tokens)::numeric / NULLIF(SUM(questions),0) AS tokens_per_question,
          SUM(cost)  / NULLIF(SUM(questions),0)           AS cost_per_question
   FROM s;
   ```
   `tokens_per_question` is computed as **Σtokens / Σquestions** (a true weighted mean), not
   the average of per-session ratios — the latter over-weights short conversations.

3. **`extremes`** — the same CTE, `ORDER BY cost DESC LIMIT 1` / `ORDER BY cost ASC LIMIT 1`,
   returning session id, kind, tokens, cost, questions.

4. **`byKind` / `byModel` / `byProvider` / `bySource` / `bySessionKind`** — `GROUP BY` with
   events, tokens, input/output split, cost, `AVG(total_tokens)`, `AVG(latency_ms)`.

5. **`daily`** — `GROUP BY date_trunc('day', created_at)` → date, events, tokens, cost.

6. **`sessions`** (paginated) — per-conversation rows for the table + CSV export.

7. **`sessionDetail`** — every event of one conversation ordered by `turn_index, created_at`.

8. **`backfillCandidates` / `markPriced`** — for the historical cost recompute.

### 4.2 `LlmTelemetryService`

Assembles DTOs, resolves the period (`days` param, default 30, max 365), resolves scope, and
owns the backfill loop (`page through unpriced rows in batches of 500 → estimate → update`).

### 4.3 API — `TelemetryAdminController` (`/api/admin/telemetry/llm`)

| Method | Path | Purpose |
|---|---|---|
| GET | `/overview` | US-1..US-6 in one payload |
| GET | `/sessions` | paginated conversation rollup (US-4 table) |
| GET | `/sessions/{id}` | drill-down: turns + every LLM call |
| GET | `/sessions.csv` | CSV export (US-7) |
| POST | `/backfill-costs` | idempotent historical repricing (US-9) |

Query params: `days`, `scope` (`tenant`\|`platform`), `kind`, `model`, `sessionKind`.

**Authorization.** Mirrors `UsageAdminController`: explicit `"ADMIN".equals(user.getRole())`
→ else 403. `scope=platform` additionally requires the caller's tenant to equal
`interviewme.telemetry.platform-tenant-id` (default `1`); otherwise the request is silently
downgraded to tenant scope **and the response echoes the effective scope**, so the UI never
lies about what it is showing.

## 5. Frontend

- **Dependency:** `recharts@^2` — the de-facto React charting library, tiny, composable, and
  it renders as SVG so it themes cleanly against MUI. (MUI X Charts was the alternative but
  its licence tier and bundle are heavier for what is one dashboard.)
- **`api/telemetryApi.ts`** — typed client over the shared `apiClient`.
- **`pages/admin/TelemetryPage.tsx`**
  - Filter bar: period (7/30/90/365d), scope toggle (only rendered for the platform tenant),
    request-kind select, model select.
  - KPI cards: total cost, total tokens, conversations, avg cost/conversation,
    avg cost/question, avg questions/conversation.
  - "Estimated at list prices" caption + unpriced-events warning `Alert`.
  - Charts: daily tokens (area, input vs output stacked) and daily cost (line);
    cost by request kind (horizontal bar).
  - Tables: by model, by request kind, top/bottom conversations (most & least expensive).
  - Conversation drill-down dialog with the per-turn event list.
  - CSV export button.
- **Route:** `/admin/telemetry` wrapped in `RequireAdmin`; entry added to the admin nav.
- **i18n:** new `telemetry.*` keys in `locales/en/admin.json` **and** `locales/pt-BR/admin.json`.
- Every interactive element gets a `data-testid`.

## 6. Tests

- **Unit** (`backend/src/test/java/...`):
  - `LlmUsageContextTest` — nesting, restore-previous, clear-on-close.
  - `LlmUsageTrackingServiceTest` — cost snapshot populated; unpriced model → `priced=false`,
    zero cost; a throwing repository never propagates.
  - `LlmTelemetryServiceTest` — scope downgrade for a non-platform admin; period clamping;
    empty-data payload has zeros, not nulls.
- **E2E** (`e2e/`): `AdminTelemetryPage` POM + `admin-telemetry.spec.ts` — admin loads the
  page and sees KPI cards; API returns a well-formed payload; non-admin gets 403.

## 7. Rollout

1. Build + deploy **DEV only**; verify `/actuator/info` reports `1.89.0`.
2. Run `POST /api/admin/telemetry/llm/backfill-costs` on DEV, confirm the priced-row count.
3. Run smoke + `admin-telemetry.spec.ts` against DEV.
4. Commit + push. PROD promotion stays gated on DEV green (root `CLAUDE.md` Rule 1) and is
   **not** part of this run.

## 8. ADR note

Recorded inline in `spec.md` §4: adopt the OTel GenAI **naming** + Micrometer, keep Postgres
as the analytical store, reject external LLM-observability SaaS. No separate ADR file — the
decision is scoped to this feature and reversible (the meters are additive).
