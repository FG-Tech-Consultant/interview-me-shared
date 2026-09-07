# Tasks 026 — Story Mining Coach

Atomic tasks. Phases 0–3 = v0.5 (ship). Phase 4 = v1.0 (future, do NOT pull into the v0.5 implementation run).

Legend: **||** = parallelizable with siblings in the same phase. **dep** = hard prerequisite. Estimates in dev-hours.

---

## Phase 0 — Scaffold (entities, migrations, session-type plumbing)

| ID    | Title                                                                                        | Dep    | Hrs | ||  |
| ----- | -------------------------------------------------------------------------------------------- | ------ | --- | --- |
| T-001 | Create Liquibase migration `add-chat-session-type.xml` adding `session_type` col + index       | —      | 0.5 | Y   |
| T-002 | Add `session_type` to master changelog YAML                                                   | T-001  | 0.1 | N   |
| T-003 | Add `ChatSessionType` enum class in `ai-chat/.../model/`                                       | —      | 0.2 | Y   |
| T-004 | Add `sessionType` field + getters to `ChatSession` entity (with `@Enumerated(STRING)`)         | T-003  | 0.3 | N   |
| T-005 | Confirm `StoryService.create(...)` and `ExperienceProjectService.create(...)` signatures; doc | —      | 0.5 | Y   |
| T-006 | Add `findActiveByProfileAndType(tenantId, profileId, type)` to `ChatSessionRepository`         | T-004  | 0.3 | Y   |
| T-007 | Verify migration runs clean on a fresh DEV DB                                                  | T-002  | 0.5 | N   |

**Phase 0 total: ~2.4h**

---

## Phase 1 — Backend API (deterministic state machine, no LLM)

| ID    | Title                                                                                              | Dep        | Hrs | ||  |
| ----- | -------------------------------------------------------------------------------------------------- | ---------- | --- | --- |
| T-101 | Create `StoryCoachStateMachine` — pure step-advancement logic, unit-testable                       | T-003      | 1.5 | Y   |
| T-102 | Define DTOs: `StoryCoachSessionDto`, `StoryCoachMessageDto`, `StoryCoachFinalizeRequest`           | T-003      | 0.5 | Y   |
| T-103 | Create `StoryCoachService` — start/resume session, persist messages, drive state machine           | T-101, T-006 | 2.0 | N |
| T-104 | Implement tenant gate in every `StoryCoachService` method (per `AGENTS.md` pattern)                | T-103      | 0.5 | N   |
| T-105 | Implement `finalize()` — transactional create of `ExperienceProject` (if new) + `Story` + session COMPLETED | T-103, T-005 | 1.5 | N |
| T-106 | Implement `abandon()`                                                                              | T-103      | 0.3 | Y   |
| T-107 | Create `StoryCoachController` with all 6 endpoints + `@PreAuthorize` + `@Transactional`            | T-103      | 1.0 | N   |
| T-108 | Unit tests for `StoryCoachStateMachine` (every step transition)                                    | T-101      | 1.0 | Y   |
| T-109 | Service test: tenant gate (cross-tenant access returns 404, never 403)                              | T-104      | 0.8 | Y   |
| T-110 | Service test: idempotent session start (active session is reused)                                   | T-103      | 0.5 | Y   |
| T-111 | Controller test: full happy path session → finalize → Story persisted                              | T-107, T-105 | 1.2 | Y |
| T-112 | Controller test: finalize with new inline `ExperienceProject` succeeds                             | T-105      | 0.8 | Y   |
| T-113 | Hand-test endpoints with curl on DEV (record findings)                                             | T-007, T-107 | 0.5 | N |

**Phase 1 total: ~12.1h**

---

## Phase 2 — Frontend page + chat-style UI

| ID    | Title                                                                                          | Dep         | Hrs | ||  |
| ----- | ---------------------------------------------------------------------------------------------- | ----------- | --- | --- |
| T-201 | Create `frontend/src/api/storyCoachApi.ts` (typed axios client with `BASE_URL` prefix)         | T-107       | 0.5 | Y   |
| T-202 | Create `useStoryCoachSession` React Query hook (queries + mutations)                           | T-201       | 1.0 | N   |
| T-203 | Build `StoryCoachWelcome` empty-state card                                                     | —           | 0.5 | Y   |
| T-204 | Build `StoryCoachChat` (transcript + input + progress indicator)                               | T-202       | 2.0 | N   |
| T-205 | Build `ProjectAnchorPicker` (existing-project select + inline-create form)                     | T-202       | 1.5 | Y   |
| T-206 | Build `StoryCoachReview` (editable 5-field form + Save / Back)                                  | T-202       | 1.5 | Y   |
| T-207 | Wire `StoryCoachPage.tsx` (composes Welcome / Chat / Review based on state)                     | T-203, T-204, T-205, T-206 | 1.0 | N |
| T-208 | Add `/story-coach` route to `App.tsx` under authenticated layout                                | T-207       | 0.2 | N   |
| T-209 | Add "Start with Coach" CTA on existing Stories list page                                        | T-208       | 0.5 | Y   |
| T-210 | Verify subpath rendering: hard-reload at `dev-apps.fhgomes.com/interviewme-app/story-coach`     | T-208       | 0.3 | N   |
| T-211 | Loading + error states (chat in-flight, finalize errors → notistack toast)                     | T-207       | 0.5 | Y   |

**Phase 2 total: ~9.5h**

---

## Phase 3 — i18n + E2E

| ID    | Title                                                                                                | Dep                | Hrs | ||  |
| ----- | ---------------------------------------------------------------------------------------------------- | ------------------ | --- | --- |
| T-301 | Create `frontend/src/i18n/locales/en/storyCoach.json` (welcome, 5 questions, review, buttons, errors) | T-207              | 0.5 | Y   |
| T-302 | Create `frontend/src/i18n/locales/pt-BR/storyCoach.json` (lockstep with en)                           | T-301              | 0.5 | N   |
| T-303 | Register `storyCoach` namespace in i18n bootstrap                                                     | T-301, T-302       | 0.2 | N   |
| T-304 | Replace any hard-coded strings in components with `t('storyCoach.*')` keys                            | T-303              | 0.5 | N   |
| T-305 | E2E `storyCoach.spec.ts` — happy path: welcome → 5 answers → review → save → Story in list           | T-208, T-303, T-113 | 1.5 | Y |
| T-306 | E2E — resume mid-session test                                                                        | T-305              | 0.8 | Y   |
| T-307 | E2E — start-new is idempotent (no duplicate sessions per AC-8)                                       | T-305              | 0.5 | Y   |
| T-308 | API-level Playwright test — cross-tenant session id returns 404                                       | T-305              | 0.8 | Y   |
| T-309 | E2E — pt-BR locale renders zero English strings on Story Coach                                        | T-302, T-305       | 0.5 | Y   |
| T-310 | Run full E2E against DEV; fix flakes                                                                  | T-305..T-309       | 1.0 | N   |
| T-311 | Bump version (MINOR), update `gradle.properties` + `frontend/package.json`                            | T-310              | 0.2 | N   |
| T-312 | Build Docker image + deploy DEV                                                                       | T-311              | 0.5 | N   |
| T-313 | Verify success metrics instrumentation events fire on DEV                                             | T-312              | 0.5 | N   |

**Phase 3 total: ~7.0h**

**v0.5 grand total: ~31h** (~4 dev-days at sustained pace)

---

## Phase 4 — v1.0 follow-up (FUTURE — DO NOT PULL INTO v0.5)

> **Marker:** these tasks are **out of scope** for the v0.5 ship. They exist here as a forward-pointer so the planner of the v1.0 spec doesn't start from scratch. **A separate spec file (e.g. `specs/0NN-story-mining-coach-v1/`) should be authored before any of these run.** No code from Phase 4 may merge until that v1.0 spec exists.

| ID    | Title                                                                                                  | Hrs (est) |
| ----- | ------------------------------------------------------------------------------------------------------ | --------- |
| T-401 | Author v1.0 spec (LLM extractor + scoring) and ADR for prompt versioning                                | spec      |
| T-402 | Add `LlmStoryExtractor` service in `ai-chat` — paragraph → STAR + skills + metrics structured output    | 4.0       |
| T-403 | Wire LLM cost tracking into existing `LlmUsage` table for `STORY_COACH` calls                           | 1.5       |
| T-404 | Add "paste a paragraph" entry path in `StoryCoachChat` (US-8)                                           | 1.5       |
| T-405 | Add Story scoring + rewrite-suggestion endpoint (US-9)                                                  | 3.0       |
| T-406 | UI: show clarity / specificity / metric-strength score + accept-rewrite button on Review screen         | 2.0       |
| T-407 | Auto-tag `story_skill` rows from extracted skills (with confidence threshold)                          | 1.5       |
| T-408 | Fallback path: LLM down → fall back to deterministic state machine (graceful degradation)              | 1.0       |
| T-409 | E2E for v1.0 paths                                                                                     | 2.0       |
| T-410 | Cost-tracking dashboard line item for Coach token usage                                                 | 1.0       |

**Phase 4 estimate: ~17.5h, plus the v1.0 spec + ADR drafting time.**
