# Tasks: MCP Catalog v0.1 — 10 Tools

**Feature ID:** 031-mcp-catalog-v01
**Status:** Not Started
**Created:** 2026-05-06
**Last Updated:** 2026-05-06

---

## Task Status Legend

- `[ ]` Not Started
- `[P]` In Progress
- `[X]` Completed
- `[B]` Blocked (add blocker note)
- `[S]` Skipped (add reason)

## Task Tags

- **[SIMPLE]** — Principle 1 (Simplicity)
- **[SECURITY]** — Principle 7
- **[OBSERV]** — Principle 6 (logging, metrics)
- **[MODULAR]** — Principle 10 (file-per-tool)
- **[BILLING]** — Principle 9 (coin awareness)
- **[TEST]** — Test infra / unit / integration
- **[BE-DEP]** — Blocked on backend endpoint (Wave 32)
- **[DOCS]** — README / smithery.yaml / spec deltas

---

## Phase 0 — Test infra & shared plumbing (4h)

- [ ] T001 [TEST] Add `vitest` + `msw` to `mcp/package.json` devDependencies (1.0h)
- [ ] T002 [TEST] Create `mcp/vitest.config.ts` with node env, coverage thresholds
       (lines 85, branches 80) (0.5h)
- [ ] T003 [TEST] Create `mcp/test/fixtures/msw-handlers.ts` with reusable handlers
       per Public API endpoint (1.0h)
- [ ] T004 [TEST] Create `mcp/test/fixtures/sample-payloads.ts` (sample masked candidate,
       full candidate, job, company, skill taxonomy) (0.5h)
- [ ] T005 [SIMPLE] Add `npm run test`, `npm run test:integration` scripts (0.25h)
- [ ] T006 [DOCS] Update `mcp/README.md` quick-start section to mention v0.1 tools (0.75h)

**Phase 0 estimate:** 4h

---

## Phase 1 — 5 priority read-only tools (16h)

### Shared infra refactor (4h)

- [ ] T100 [MODULAR] Split `mcp/src/api/client.ts` into `client.ts` + `errors.ts` +
       `logger.ts`; introduce `mapHttpError(status, body, requestCtx)` per REQ-012 (1.5h)
- [ ] T101 [OBSERV] Implement `logToolCall({ tool, latencyMs, status, ... })` writing
       JSON to stderr; redact Authorization header; truncate free-text inputs (0.75h)
- [ ] T102 [SIMPLE] Implement `withRetry()` — exponential 250/500/1000ms, idempotent GETs
       only (0.75h)
- [ ] T103 [SECURITY] Verify token refresh serialization in `auth/tokenStore.ts`
       (no parallel refresh races); add unit test if missing (1.0h)

### Tool: `search_candidates` (2h)

- [ ] T110 [MODULAR] Create `mcp/src/tools/search-candidates.ts` — Zod schema (role,
       seniority enum, location, skills[], page, size) (0.5h)
- [ ] T111 [SIMPLE] Add `api.searchCandidates(...)` method calling
       `GET /api/public/v1/candidates/search` (0.25h)
- [ ] T112 [BE-DEP] Note: backend filter params NOT shipped today (BE-DEP-2). Tool sends
       params best-effort; backend currently ignores. Document in tool description. (0.25h)
- [ ] T113 [TEST] Unit test — happy path, empty filters, error mapping for 400/401/429
       (1.0h)

### Tool: `get_candidate` (2h)

- [ ] T120 [MODULAR] Create `mcp/src/tools/get-candidate.ts` — Zod input `{ id: number }`
       (0.5h)
- [ ] T121 [BILLING] Tool description includes "DEBITS COINS — default 10" (0.25h)
- [ ] T122 [SIMPLE] `api.getCandidate(id)` reuses existing `revealCandidate` logic but
       with renamed method (0.25h)
- [ ] T123 [SECURITY] Wrap response in `[USER_CONTENT_BEGIN]...[END]` (0.25h)
- [ ] T124 [TEST] Unit test — 200 happy path, 402 → mapped error with billing URL,
       wrapping marker present (0.75h)

### Tool: `get_job` (2.5h)

- [ ] T130 [MODULAR] Create `mcp/src/tools/get-job.ts` — Zod `{ slug: string }` (0.5h)
- [ ] T131 [BE-DEP] `api.getJobBySlug(slug)` calls
       `GET /api/public/v1/jobs/by-slug/{slug}` — endpoint MISSING (BE-DEP-1) (0.25h)
- [ ] T132 [SIMPLE] Output includes `fitScoreBreakdown` field (may be empty until backend
       extends `PublicApiJobResponse`) (0.25h)
- [ ] T133 [TEST] Unit test happy path + 404 (1.0h)
- [ ] T134 [B] Integration test — **BLOCKED** by BE-DEP-1; `test.skip` with reason (0.5h)

### Tool: `score_candidate_for_job` (2.5h)

- [ ] T140 [MODULAR] Create `mcp/src/tools/score-candidate-for-job.ts` — Zod
       `{ candidate_id, job_id }` (0.5h)
- [ ] T141 [BE-DEP] `api.scoreCandidateForJob(candidateId, jobId)` calls
       `POST /api/public/v1/jobs/{jobId}/score-candidate/{candidateId}` —
       endpoint MISSING (BE-DEP-4); coordinate possible reuse of Wave 029 reverse-fit
       infrastructure (0.5h)
- [ ] T142 [BILLING] Description: "Costs 1 coin per call (configurable)" (0.25h)
- [ ] T143 [TEST] Unit test — happy path + 402 (1.0h)
- [ ] T144 [B] Integration test — **BLOCKED** by BE-DEP-4; `test.skip` (0.25h)

### Tool: `list_open_jobs` (1.5h)

- [ ] T150 [MODULAR] Create `mcp/src/tools/list-open-jobs.ts` — Zod
       `{ tenantSlug?, page?, size? }` (0.5h)
- [ ] T151 [SIMPLE] `api.listOpenJobs(...)` calls `GET /api/public/v1/jobs?status=OPEN`
       (existing) (0.25h)
- [ ] T152 [TEST] Unit test + integration test against DEV (0.75h)

### Phase 1 wrap (1.5h)

- [ ] T190 [MODULAR] Refactor `mcp/src/server.ts` to register-from-array pattern;
       remove existing ad-hoc tools/resources/prompts (1.0h)
- [ ] T191 [DOCS] Update `mcp/smithery.yaml` — bump description, scopes list, new
       env var defaults (0.25h)
- [ ] T192 [DOCS] Bump `mcp/package.json` to `0.1.0-alpha.1` (0.25h)

**Phase 1 estimate:** 16h

---

## Phase 2 — 3 secondary read-only tools (8h)

### Tool: `interview_candidate` (3h)

- [ ] T210 [MODULAR] Create `mcp/src/tools/interview-candidate.ts` — Zod
       `{ id: number, question: string }` (0.5h)
- [ ] T211 [BE-DEP] `api.interviewCandidate(id, question)` calls
       `POST /api/public/v1/candidates/{id}/interview` — endpoint MISSING (BE-DEP-5) (0.5h)
- [ ] T212 [BILLING] Description: "Costs 2 coins per question (default)" (0.25h)
- [ ] T213 [SECURITY] Wrap candidate's RAG-grounded answer in untrusted-content markers
       (0.25h)
- [ ] T214 [TEST] Unit test — happy path with citations, 402, 5xx (1.0h)
- [ ] T215 [B] Integration test — **BLOCKED** by BE-DEP-5 (0.5h)

### Tool: `get_company` (1.5h)

- [ ] T220 [MODULAR] Create `mcp/src/tools/get-company.ts` — Zod `{ slug: string }` (0.5h)
- [ ] T221 [SIMPLE] `api.getCompany(slug)` calls `GET /api/public/v1/companies/{slug}`
       (existing) (0.25h)
- [ ] T222 [SECURITY] Wrap company description in untrusted-content markers (0.25h)
- [ ] T223 [TEST] Unit + integration test against DEV (0.5h)

### Tool: `get_skill_taxonomy` (2h)

- [ ] T230 [MODULAR] Create `mcp/src/tools/get-skill-taxonomy.ts` — Zod
       `{ category?: string }` (0.5h)
- [ ] T231 [BE-DEP] `api.getSkillTaxonomy(category?)` calls
       `GET /api/public/v1/skills/taxonomy` — endpoint MISSING (BE-DEP-6) (0.5h)
- [ ] T232 [TEST] Unit test happy path (0.5h)
- [ ] T233 [B] Integration test — **BLOCKED** by BE-DEP-6 (0.5h)

### Phase 2 wrap (1.5h)

- [ ] T290 [MODULAR] Register 3 new tools in `server.ts` array (0.25h)
- [ ] T291 [DOCS] Update `smithery.yaml` description: "8 tools shipped" (0.25h)
- [ ] T292 [DOCS] Bump to `0.1.0-alpha.2` (0.25h)
- [ ] T293 [TEST] Run full unit suite; fix any regressions (0.75h)

**Phase 2 estimate:** 8h

---

## Phase 3 — 2 write tools + audit (8h)

### Tool: `get_application_pipeline` (2h)

- [ ] T310 [MODULAR] Create `mcp/src/tools/get-application-pipeline.ts` — Zod
       `{ job_id, page?, size? }` (0.5h)
- [ ] T311 [SIMPLE] `api.getApplicationPipeline(jobId, page, size)` calls
       `GET /api/public/v1/jobs/{id}/applications` (existing) (0.25h)
- [ ] T312 [OBSERV] Confirm backend writes audit row (Wave 020); document in tool
       description (0.25h)
- [ ] T313 [TEST] Unit + integration test (1.0h)

### Tool: `submit_application` (4h)

- [ ] T320 [MODULAR] Create `mcp/src/tools/submit-application.ts` — Zod
       `{ job_id, candidate_id, context: { coverLetter?, answers? } }` (0.5h)
- [ ] T321 [BE-DEP] `api.submitApplication(jobId, candidateId, context)` calls
       `POST /api/public/v1/jobs/{jobId}/applications` — endpoint MISSING (BE-DEP-7) (0.5h)
- [ ] T322 [SIMPLE] Output: `{ applicationId, chatSessionUrl, status }` (0.25h)
- [ ] T323 [SECURITY] Description: "WRITE — submits application on behalf of candidate.
       Audit log row written. Idempotent on (job_id, candidate_id)." (0.25h)
- [ ] T324 [TEST] Unit test — happy path, 403 (wrong scope), 409 (duplicate idempotent)
       (1.5h)
- [ ] T325 [B] Integration test — **BLOCKED** by BE-DEP-7 (1.0h)

### Phase 3 wrap (2h)

- [ ] T390 [MODULAR] Register final 2 tools in server.ts array (0.25h)
- [ ] T391 [DOCS] Update README.md with manual UAT checklist (Smithery inspector → list
       tools → call each → verify scenarios 1, 2, 3 from spec) (0.75h)
- [ ] T392 [DOCS] Update `smithery.yaml`: "10 tools shipped — v0.1.0" (0.25h)
- [ ] T393 [DOCS] Bump `mcp/package.json` to `0.1.0` (final) (0.25h)
- [ ] T394 [DOCS] Final coverage report; verify ≥ 85% lines / 80% branches (0.5h)

**Phase 3 estimate:** 8h

---

## Phase 4 — Manual UAT & Smithery publication (4h)

- [ ] T400 [TEST] Run `npm run build && npm test` — all green (0.5h)
- [ ] T401 [TEST] Manual: install on clean machine via `npx @smithery/cli install
       interview-me`; `tools/list` shows 10 (0.5h)
- [ ] T402 [TEST] Manual: Smithery MCP inspector → connect to DEV → call each unblocked
       tool — verify JSON output, no transport errors (1.0h)
- [ ] T403 [TEST] Manual: Connect Claude Desktop → run scenario 1 (search candidates)
       (0.5h)
- [ ] T404 [TEST] Manual: scenario 2 (reveal with coin debit) — verify
       `walletBalanceAfter` decreases (0.5h)
- [ ] T405 [TEST] Manual: scenario 3 (submit application) — only after BE-DEP-7
       lands; otherwise `[S]` skipped pending Wave 32 (0.5h)
- [ ] T406 [DOCS] Publish to npm: `npm publish --access public`; verify Smithery picks
       it up (0.5h)

**Phase 4 estimate:** 4h

---

## Backend Dependencies — flag for Wave 32

These do NOT belong to this feature's task list, but are required for full E2E success.
Coordinate with backend team:

- **BE-DEP-1** — `GET /api/public/v1/jobs/by-slug/{slug}` (Phase 1 blocker)
- **BE-DEP-2** — Filter params on `/candidates/search` (Phase 1 — soft blocker)
- **BE-DEP-3** — Confirm `walletBalanceAfter` field on `/candidates/{id}` (Phase 1)
- **BE-DEP-4** — `POST /jobs/{id}/score-candidate/{cid}` (Phase 1 blocker; reuse Wave 029?)
- **BE-DEP-5** — `POST /candidates/{id}/interview` (Phase 2 blocker)
- **BE-DEP-6** — `GET /skills/taxonomy` (Phase 2 blocker)
- **BE-DEP-7** — `POST /jobs/{id}/applications` (Phase 3 blocker)

---

## Blocked Tasks

- T134 (`get_job` integration) — **BLOCKED** by BE-DEP-1
- T144 (`score_candidate_for_job` integration) — **BLOCKED** by BE-DEP-4
- T215 (`interview_candidate` integration) — **BLOCKED** by BE-DEP-5
- T233 (`get_skill_taxonomy` integration) — **BLOCKED** by BE-DEP-6
- T325 (`submit_application` integration) — **BLOCKED** by BE-DEP-7
- T405 (manual UAT scenario 3) — **BLOCKED** by BE-DEP-7

All blocked tasks ship as `test.skip(reason)` in the integration suite. They unblock
incrementally as Wave 32 endpoints land.

---

## Skipped Tasks

(none — populated as Phase progresses if scope deltas occur)

---

## Notes

- The current `mcp/src/server.ts` ships ~6 ad-hoc tools + 3 resources + 3 prompts. v0.1
  is a **breaking** rewrite. Anyone depending on `aggregations.wave_overview` or
  `profile.bullet.rewrite` will need to wait for v0.2/v0.3 OR pin to `0.0.x`.
- Tool names use `snake_case` per strategy doc 5.3 (NOT `dot.case`).
- Per `src/CLAUDE.md` autonomy rules: NO Java backend changes in this feature; backend
  endpoint specs are a separate Wave (32).
- Per `src/CLAUDE.md` versioning: this feature does NOT touch `gradle.properties` or
  `frontend/package.json`. The MCP package versioning is independent (semver of
  `@fhgomes/interview-me-mcp`).

---

## Progress Summary

**Total Tasks:** 56 (numbered T001–T406, with phase wraps)
**Phase 0 (infra):** 6 tasks / ~4h
**Phase 1 (5 read-only):** 24 tasks / ~16h
**Phase 2 (3 read-only):** 13 tasks / ~8h
**Phase 3 (2 write):** 9 tasks / ~8h
**Phase 4 (UAT + publish):** 7 tasks / ~4h

**Estimated total dev effort:** ~40h (~5 working days at full focus, 4 if focused)
**Blocked subset (integration tests):** 6 tasks pending Wave 32 — package still ships
with unit tests + unblocked integration coverage

**Completed:** 0
**In Progress:** 0
**Blocked (by BE deps):** 6 (integration tests for missing endpoints)

---

**Last Updated:** 2026-05-06
**Next Review:** When Phase 1 begins
