# Plan 056

## Kit
`fhgKitVersion=0.1.0 → 0.3.0` in `src/gradle.properties` (resolved from `~/.m2`, then GitHub Packages; nothing else in the
build changes). 0.3.0 adds `io.github.fhgomes.fhgkit.llm.ledger.export` (`LedgerExporter`, `ExportSource`,
`ExportCursorStore`, `ExportRowMapper`, `ExportEventIds`, `ExporterConfig`) and the `TokenUsage` cache parts (not used: §5).
The existing `aichat.kit` adapters keep compiling against 0.3.0 unchanged (3-argument `TokenUsage` constructor kept).

## Code (`src/ai-chat`, package `com.interviewme.aichat.ledger`)
| Class | Role |
|---|---|
| `LlmUsageExportRow` | the exportable slice of a row; no field for text, hash or session id |
| `LlmUsageEventLedgerMapper` | `ExportRowMapper`: the table of spec §5 |
| `JdbcLlmUsageExportSource` | `ExportSource`: keyset read, explicit column list |
| `JdbcAiLedgerCursorStore` | `ExportCursorStore`: upsert/select on `ai_ledger_cursor` |
| `AiLedgerExportProperties` | `interviewme.features.ai-ledger-export.*` (record, key never printed) |
| `AiLedgerExportConfiguration` | registers the properties only when the flag is on |
| `AiLedgerExportJob` | builds `LedgerClient` + `LedgerExporter`; `@Scheduled` every 5 min; single-flight; never throws |

All beans are `@ConditionalOnProperty(interviewme.features.ai-ledger-export.enabled=true)`. `Application` already has
`@EnableScheduling`; with the flag OFF the job class is not instantiated, so Spring registers no task.

## Schema (`src/sboot/.../db/changelog`)
Two files, one logical change each: the cursor table, and the `(created_at, id)` index. Both `MARK_RAN` preconditions,
`<rollback>`, appended to `db.changelog-master.yaml`.

## Config
`application.yml` `interviewme.features.ai-ledger-export.*` from env; both compose files pass the five env names through.

## Tests
- `ai-chat` (JUnit 5, no Spring context except `ApplicationContextRunner`): mapper, properties, flag, job (loopback `HttpServer`
  as the ledger, in-memory source/store).
- `sboot` integration (Testcontainers, `pgvector/pgvector:pg18`, as `:backend`): master up to the changeset before ours, table
  populated, our two changesets, rerun = MARK_RAN, source paging, whole job twice, rollback. `sboot` gets the Testcontainers
  test dependencies and the two Docker client property files that `:backend` already uses.

## Release
`appVersion` and `frontend/package.json` (+ lock) `1.94.1 → 1.95.0`. See spec §8 for the rollout; this wave does not build
the image or deploy.

## Docs
`docs/ai/port-ledger.md`: kit 0.3.0 note and the export. Spec ROADMAP is not touched.
