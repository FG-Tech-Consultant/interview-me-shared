# Tasks — Spec 056 ai-ledger export

Legend: `[x]` done on this branch, `[ ]` belongs to the rollout (spec §8), done by the session that owns the environments.

## Phase 1 — Foundation
- [x] **T-001** `fhgKitVersion=0.3.0`; version `1.95.0` in `gradle.properties`, `frontend/package.json`, lock.
- [x] **T-002** Changeset `20261109190905-create-ai-ledger-cursor.xml` (MARK_RAN, rollback), registered.
- [x] **T-003** Changeset `20261109190915-add-index-llm-usage-event-created-id.xml` (MARK_RAN, rollback), registered.

## Phase 2 — Tests first (red), then code (green)
- [x] **T-004** Tests: `LlmUsageEventLedgerMapperTest`, `AiLedgerExportPropertiesTest`, `AiLedgerExportFlagTest`,
  `AiLedgerExportJobTest` against stubs: 18 of 24 red.
- [x] **T-005** `LlmUsageEventLedgerMapper`, `JdbcLlmUsageExportSource`, `JdbcAiLedgerCursorStore`, `AiLedgerExportJob`: 24/24 green.
- [x] **T-006** `application.yml` properties; compose pass-through (DEV and PROD); `extra_hosts` checked (present in both).

## Phase 3 — Integration
- [x] **T-007** `AiLedgerExportChangesetIntegrationTest` (sboot, Testcontainers) on a populated table.
- [x] **T-008** `:ai-chat:test`, `:sboot:bootJar -x test`.
- [x] **T-009** `docs/ai/port-ledger.md` note.

## Phase 4 — Rollout (not part of this branch)
- [ ] **T-010** Ledger: APP keys `interviewme` DEV and PROD.
- [ ] **T-011** Release 1.95.0 flag OFF → DEV; verify the changesets ran and the log shows no export.
- [ ] **T-012** DEV flag ON, SC-001..SC-003.
- [ ] **T-013** PROD flag ON after DEV green (when asked); SC-004.
