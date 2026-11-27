# Spec 056 — llm_usage_event export to the AI ledger (the third star)

**Status:** Merged to `main` (f914772, v1.95.0) and live on DEV with the flag ON since 2026-11-09 19:35Z; PROD still
v1.94.1 with the flag OFF, waiting for Fernando's go
**Target version:** v1.95.0 (MINOR — flagged feature)
**Owner:** Fernando Gomes
**Created:** 2026-11-09
**Derived from:** ai-ledger spec `003-third-star-kit-exporter` (+ `004-cache-aware-cost` for the cache parts) and
`docs/stars/how-a-star-connects.md` of the ai-ledger repo.

---

## 1. Problem

cfp-radar and fhmentor already push one event per model call to the shared AI ledger, so the ledger shows cross-app spend
and budgets. InterviewMe, the only multi-tenant star and the heaviest LLM user, is missing: the ledger's
`groupBy=app` view shows two apps. Every InterviewMe call is already recorded in `llm_usage_event` (Wave 39, Spec 049),
with tenant, user, provider, model, request kind, tokens, latency and a list-price cost snapshot; nothing sends it out.

fhg-kit-llm 0.3.0 ships the export loop once (`LedgerExporter` over three ports), so InterviewMe writes only what is
its own: the source over its table, the cursor store, the row mapper and the schedule.

## 2. Goals

1. A job every 5 minutes sends the `llm_usage_event` rows after a cursor to the ledger, oldest first, through
   `LedgerExporter`. The cursor is the retry: a ledger outage loses nothing, a re-run sends nothing new.
2. The ledger count per month for app `interviewme` equals `count(*)` of `llm_usage_event` for the same months.
3. Flag OFF (the shipped default) means the job is **not scheduled**, no bean exists and nothing is read.
4. Nothing from a conversation ever leaves: no prompt, no completion, no visitor text, no `prompt_hash`, no
   `chat_session_id`.

## 3. Non-goals

- Failure rows: `llm_usage_event` is success-only (see §5), so the ledger sees completed calls only. Recording failures is
  a schema change for a later wave.
- Capturing prompt-cache tokens in the LLM client (see §5, cache parts).
- Any change to the write path (`LlmUsageTrackingService`, `LlmUsageEventRecorder`) or to existing telemetry/BYOK
  queries. The export reads; it never writes `llm_usage_event`.
- Migrating the other stars' hand-written exporters (their own next touch).

## 4. User stories

### US1 — InterviewMe calls land in the ledger with their tenant (P1)
Given the flag ON in DEV with URL and key, when the job runs, then every row after the cursor (settled for 1 minute) is sent
with `id` = a stable UUID derived from the row id and `tenantId` = the row's tenant; the second run sends nothing.

### US2 — the flag OFF costs nothing (P1)
Given `INTERVIEWME_AI_LEDGER_ENABLED` unset or `false`, the application boots without any export bean, the scheduler has no
export task, the database is not read, and a half-set URL/key is never validated.

### US3 — an outage is harmless (P1)
Given the ledger down or refusing the key, chat and every other AI action work as before; the pass stops with the cursor kept
and the next pass resends the same batch (the ledger de-duplicates by event id).

### US4 — no content leaves (P1)
The wire body for any row carries only the mapped fields of §5. A test with a populated `prompt_hash` and `chat_session_id`
asserts neither appears.

## 5. Design decisions

### Mapping (row → kit `AiUsageEvent`)

| `llm_usage_event` | Event | Note |
|---|---|---|
| `id` (BIGINT) | `id` | `ExportEventIds.stable("interviewme","llm_usage_event",id)`: the row id is not a UUID; stable across runs |
| `created_at` | `occurredAt` | same instant (the recorder stores the event's `occurredAt` there) |
| `provider`, `model` | `model.provider`, `model.modelId` | verbatim |
| `request_kind` | `purpose` | upper-case, at most 64, blank → `UNKNOWN` |
| — | `outcome` | always `OK` (decision below) |
| `input_tokens`, `output_tokens` | `tokens.input`, `tokens.output` | exact; `input` is the whole prompt |
| — | `tokens.cacheRead`, `tokens.cacheWrite` | `0/0` (decision below) |
| `latency_ms` | `latency` | null → 0 |
| `tenant_id`, `user_id` | `tenantId`, `userId` | opaque strings; `user_id` null for anonymous flows |
| `source`, `session_kind`, `turn_index`, `pricing_model` | `attributes` | only these four, only when present |
| `est_input_cost`, `est_output_cost`, `est_total_cost`, `pricing_model` | `cost` | `ESTIMATED` USD when `priced`; otherwise no cost (the ledger prices on its own table) |
| `chat_session_id`, `prompt_hash`, `total_tokens` | — | never read |

- **Outcome.** The table has no failure marker: no status/error column, and `LlmUsageEventRecorder`'s Javadoc states the ledger
  "is success-only (the caller only records `OK` events)". Decision: `OK` for every row. A failed call produces no row, so
  the ledger's `failed` count for `interviewme` will be 0; that is accurate for what is recorded, not a claim that no call failed.
- **Cache parts.** `llm_usage_event` has no cache columns; prompt-cache tokens are already folded into `input_tokens` (`ClaudeLlmClient` sums
  `cache_creation_input_tokens` and `cache_read_input_tokens` into the input count; the OpenAI-compatible path takes the
  proxy's `prompt_tokens`, which includes them), and the proxy's `cache_breakdown` (ledger spec 004) is not read by any LLM client. Decision: send
  `cacheRead=0, cacheWrite=0` (the ledger then prices the whole prompt at the input rate when it prices at all). Capturing the
  split means a new column, a client change and a backfill policy: a separate wave, not a tiny safe change.
- **Cost.** Sent as the row's own snapshot when `priced=true` (so the ledger and InterviewMe's dashboard agree to the cent),
  with `pricedAs = pricing_model`. Unpriced rows send no cost; the ledger marks them `UNKNOWN_MODEL`/prices them itself.
- **Ids.** `UUID.nameUUIDFromBytes("interviewme:llm_usage_event:<id>")`. Deleting the cursor row only makes the next pass resend
  history as duplicates.
- **Cursor** `(created_at, id)` in table `ai_ledger_cursor` (one row per export name, today `llm-usage-event`). Rows are read
  `WHERE created_at < now() − 1 min AND (created_at, id) > cursor ORDER BY created_at, id LIMIT n`, backed by the new index
  `idx_llm_usage_event_created_id (created_at, id)`; none of the existing indexes starts with `created_at` alone.
- **Where.** Module `ai-chat`, package `com.interviewme.aichat.ledger` (next to the `kit` adapters, which own the entity).
  Plain JDBC (`JdbcTemplate`), like the two reference stars: the scheduler has no request and no tenant, and the read must
  see every tenant.
- **Configuration is non-fatal.** Flag ON with a blank URL or key, or a URL the kit refuses, logs once at startup and the job
  does nothing; it never fails the boot (telemetry must not take the application down). Misconfiguration shows as the log
  line and as zero events in the ledger.
- **One pass at a time.** An `AtomicBoolean` guards `runOnce()` (the kit forbids concurrent passes of one export). The app is
  a single instance per environment, so no ShedLock.

### Properties (`application.yml`, all from the environment)

| Property | Env var | Default |
|---|---|---|
| `interviewme.features.ai-ledger-export.enabled` | `INTERVIEWME_AI_LEDGER_ENABLED` | `false` |
| `...base-url` | `INTERVIEWME_AI_LEDGER_BASE_URL` | empty |
| `...api-key` | `INTERVIEWME_AI_LEDGER_API_KEY` | empty |
| `...batch-size` | `INTERVIEWME_AI_LEDGER_BATCH_SIZE` | empty = 200 (1..500) |
| `...timeout-seconds` | `INTERVIEWME_AI_LEDGER_TIMEOUT_SECONDS` | empty = 10 |
| `...cron` (optional) | — | `0 */5 * * * *` (UTC) |

Both compose files pass these through (`INTERVIEWME_AI_LEDGER_*:-` defaults), because they list container environment
variables explicitly: a `.env` line reaches the container only through that list. Both already have
`extra_hosts: host.docker.internal:host-gateway`.

## 6. Requirements

- **FR-001** `LlmUsageEventLedgerMapper`, `JdbcLlmUsageExportSource`, `JdbcAiLedgerCursorStore`, `AiLedgerExportJob`,
  `AiLedgerExportProperties` in `com.interviewme.aichat.ledger`; every bean `@ConditionalOnProperty(...enabled=true)`.
- **FR-002** Liquibase `20261109190905-create-ai-ledger-cursor.xml` and `20261109190915-add-index-llm-usage-event-created-id.xml`:
  `<preConditions onFail="MARK_RAN">`, `<rollback>`, registered at the end of the master, safe on a populated table.
- **FR-003** `fhgKitVersion=0.3.0`; `appVersion` and `frontend/package.json` (and its lock) at `1.95.0`.
- **FR-004** Unit tests: mapping, flag OFF (no bean, no scheduled task, no read), cursor idempotency on re-run, stable ids,
  failure keeps the cursor. Integration test (Testcontainers): changesets on a populated table, MARK_RAN on rerun, keyset
  source, whole job twice, rollback.
- **FR-005** No chat/visitor content, prompt text or prompt hash in the event or in any committed fixture.

## 7. Success criteria

- **SC-001** DEV: ledger `groupBy=app` count for `interviewme` per month = `count(*)` of `llm_usage_event` per month
  (rows older than the ledger's 400-day window would be rejected as `OCCURRED_AT_TOO_OLD`; the table starts 2026-05).
- **SC-002** Resending the whole history changes no row in the ledger (duplicates only).
- **SC-003** Ledger stopped for 10 minutes on DEV: chat keeps working; after restart the exporter catches up (count equal).
- **SC-004** PROD after release: the ledger lists `cfp-radar`, `fhmentor` and `interviewme` for the month.

### DEV evidence (2026-11-09, checked by the ai-ledger session against ledger DEV 0.3.0 → 0.4.0)

| Check | Result |
|---|---|
| Boot | changesets ran in 165 ms (table) + 91 ms (index); `ai ledger export is on url=…18101/ai-ledger/ batchSize=200`; smoke 5/5 |
| Backfill | 4 ticks (19:40–19:55Z), 4000 rows per pass (`stoppedBy=MAX_BATCHES`, star contract §5); cursor ended at id 14602 |
| **SC-001** | ledger has 14602 events and 14602 distinct `event_id`; per month 05=56, 06=69, 07=202, 08=798, 09=13299, 10=178 = `count(*)` of the table; 32 tenants in May |
| **SC-002** | cursor row deleted at 19:55:44Z; tick 20:00:11Z `sent=4000 duplicates=4000`, ledger still 14602 |
| SC-003 | not run as a 10-minute stop; the ledger 0.4.0 restart during the resend was absorbed by the cursor (no row lost) |
| Pricing | 194 rows (`codex/gpt-5.5`, `gpt-5.1-codex-mini`) are `UNKNOWN_MODEL` in the ledger on purpose: they are already `priced=false` here and the ledger does not guess prices |

PROD volume at the same date: 1007 rows / 824 kB in `llm_usage_event`, so the plain `CREATE INDEX` is the right call.

## 8. Rollout

Order matters: DEV first, evidence, then PROD (Fernando's rule for live-capable flags; ledger spec 003 scope 2). Deploys are
done by the session that owns InterviewMe; this spec only defines what to do.

1. **Ledger side** (ledger session): create an APP key `interviewme` for DEV and another for PROD through the panel API; the
   secret goes only to the star's `.env` (mode 600), never to git, compose or a log.
2. **Release v1.95.0 with the flag OFF** (default). The changesets run at boot: an empty `ai_ledger_cursor` table and one index
   on `llm_usage_event` (sub-second at the current volume; MARK_RAN on a rerun). With the flag OFF nothing else changes. Build:
   `cd src && bash buildImage.sh 1.95.0` after cleaning `src/sboot/build/libs/`; never under sudo for Gradle.
3. **DEV ON**: add to `src/others/docker/.env` the five names below, set `INTERVIEWME_AI_LEDGER_ENABLED=true`, recreate the app
   container. Base URL from the container: `http://host.docker.internal:18101/ai-ledger/` (trailing slash required).
4. **DEV evidence**: the log line `ai ledger export is on url=… batchSize=200` at boot, then `ai ledger export sent=N` on the
   first tick and silence afterwards; `select * from ai_ledger_cursor` has one row; ledger `GET /api/v1/spend?month=…&groupBy=app`
   lists `interviewme` and `calls` equals `count(*)` of the table for the same month (SC-001); a second tick adds nothing.
   Smoke: `cd e2e && TEST_ENV=dev npx playwright test smoke.spec.ts`.
5. **PROD ON** only after DEV is green and when Fernando asks: same in `src/.env` with the PROD key and
   `http://host.docker.internal:18100/ai-ledger/`; deploy with `-p interview-me-prj`. PROD gets only `GET /actuator/health|info`
   for validation (Rule 4); the ledger-side count check (SC-004) is a read on the ledger, not a test against InterviewMe PROD.
6. **Rollback**: set `INTERVIEWME_AI_LEDGER_ENABLED=false` (or remove the line) and recreate the container: the job disappears
   (not scheduled). The cursor table and the index stay, harmless; dropping them is the changesets' `<rollback>` and is never
   needed to stop the export. To resend history, delete the row of `ai_ledger_cursor`; the ledger answers duplicates.
7. **Env names** (values only in the `.env` files): `INTERVIEWME_AI_LEDGER_ENABLED`, `INTERVIEWME_AI_LEDGER_BASE_URL`,
   `INTERVIEWME_AI_LEDGER_API_KEY`; optional `INTERVIEWME_AI_LEDGER_BATCH_SIZE`, `INTERVIEWME_AI_LEDGER_TIMEOUT_SECONDS`.
8. **Firewall**: ufw already allows 18100/18101 from `172.16.0.0/12`; InterviewMe's networks are `172.18` (PROD) and `172.19`
   (DEV), inside that range.

## 9. Risks

| Risk | Mitigation |
|---|---|
| Index build blocks inserts on a large table | plain `CREATE INDEX` holds a SHARE lock only while building; at tens of thousands of rows that is well under a second. Re-evaluate with `CONCURRENTLY` (`runInTransaction=false`) if the table ever holds millions of rows |
| First backfill of old rows rejected as too old | the table starts 2026-05, inside the ledger's 400-day window |
| Ledger down or key revoked | cursor kept, WARN once per pass, next pass resends; chat unaffected |
| Content leak | row type has no field for text/hash/session id; explicit SQL column list; tests assert absence |
| Flag ON with a typo in the URL | logged at startup, job idle; the boot is not failed |
