# Tasks — Spec 049 LLM Telemetry & Cost Analytics

Legend: `[P]` = parallelisable with siblings in the same phase.

## Phase 1 — Ledger foundation (blocks everything)

- **T-001** Migration `20260818120000-alter-llm-usage-event-telemetry.xml`: add 8 columns +
  4 indexes, all `preConditions onFail=MARK_RAN`, with `<rollback>`. Register in
  `db.changelog-master.yaml`.
- **T-002** Extend `LlmUsageEvent` entity with the 8 fields; `@PrePersist` defaults
  (costs → `BigDecimal.ZERO`, `priced` → false).
- **T-003** `LlmUsageContext` turn-scoped holder (`AutoCloseable` handle, restore-previous).
- **T-004** Add `micrometer-core` to `ai-chat/build.gradle.kts`.

## Phase 2 — Write path

- **T-005** `LlmUsageTrackingService`: inject `LlmPricingService` + `ObjectProvider<MeterRegistry>`;
  snapshot cost, read `LlmUsageContext`, emit `gen_ai.*` meters. All inside the existing
  swallow-and-warn boundary.
- **T-006** `ChatMessageRepository.countBySessionIdAndRole(...)`.
- **T-007** [P] Wire turn scope in `ChatService.doProcess`.
- **T-008** [P] Wire turn scope in `JobFitChatService`.
- **T-009** [P] Wire turn scope in `ApplicationChatService` (both router call sites).

## Phase 3 — Read path

- **T-010** Telemetry DTO records (`TelemetryOverview`, `TotalsDto`, `ConversationStatsDto`,
  `ExtremeConversationDto`, `BreakdownRowDto`, `DailyPointDto`, `SessionRowDto`,
  `SessionDetailDto`, `TurnEventDto`).
- **T-011** `LlmTelemetryRepository` — native queries: totals, conversationStats (CTE +
  `percentile_cont`), extremes, byKind/byModel/byProvider/bySource/bySessionKind, daily,
  sessions (paginated), sessionDetail, unpriced-page + priced-update for backfill.
- **T-012** `LlmTelemetryService` — period/scope resolution, DTO assembly, CSV rendering,
  batched cost backfill.
- **T-013** `TelemetryAdminController` — 5 endpoints, ADMIN gate, platform-scope gate with
  effective-scope echo.
- **T-014** `interviewme.telemetry.platform-tenant-id` property (default 1) in
  `application.yml` + a `@ConfigurationProperties` holder.

## Phase 4 — Frontend

- **T-015** Add `recharts` to `frontend/package.json`.
- **T-016** `api/telemetryApi.ts` typed client.
- **T-017** `pages/admin/TelemetryPage.tsx` — filters, KPI cards, charts, breakdown tables,
  extremes, drill-down dialog, CSV export, estimate/unpriced disclaimers, `data-testid`s.
- **T-018** Route `/admin/telemetry` in `App.tsx` under `RequireAdmin` + admin nav entry.
- **T-019** i18n `telemetry.*` keys in `locales/en/admin.json` AND `locales/pt-BR/admin.json`.

## Phase 5 — Tests & verification

- **T-020** [P] Unit: `LlmUsageContextTest`.
- **T-021** [P] Unit: `LlmUsageTrackingServiceTest` (cost snapshot, unpriced, never-throws).
- **T-022** [P] Unit: `LlmTelemetryServiceTest` (scope downgrade, period clamp, empty payload).
- **T-023** E2E: `e2e/src/pages/AdminTelemetryPage.ts` POM + export from `pages/index.ts`.
- **T-024** E2E: `e2e/src/tests/admin-telemetry.spec.ts`.
- **T-025** Verify: `./gradlew :sboot:bootJar -x test`, `cd frontend && npx tsc --noEmit`,
  `cd e2e && npx tsc --noEmit`.

## Phase 6 — Ship (DEV only)

- **T-026** Bump `appVersion=1.89.0` + `frontend/package.json` to `1.89.0`.
- **T-027** `bash buildImage.sh 1.89.0` (clear `sboot/build/libs/` first) + tag `latest`.
- **T-028** Deploy DEV (`src/others/docker`), wait for `/actuator/info` = 1.89.0.
- **T-029** Run cost backfill on DEV; record priced-row count.
- **T-030** Smoke + `admin-telemetry.spec.ts` against DEV.
- **T-031** Commit + push. **PROD promotion NOT in scope** (gated per root `CLAUDE.md`).
