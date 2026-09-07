# Spec 026 — Story Mining Coach (D1)

**Wave target:** Wave 31 (D1 — gateway feature for ICP-A)
**Status:** Draft
**Owner:** Fernando
**Last updated:** 2026-05-06

---

## 1. Problem statement

Today the candidate-side product asks developers to fill four blank STAR fields (Situation / Task / Action / Result) per Story, plus link them to an `ExperienceProject`, plus tag skills, plus declare metrics. **90% of devs never fill this cold** — they don't know what STAR is, they don't have time, and the empty form gives them no scaffolding. The result: most candidate profiles on Interview Me are skeletal, which kneecaps every downstream feature that depends on rich stories (job-fit chat, public profile, recruiter masked search, salary benchmark, future Career GPS). **Story Mining Coach** is a chat-style guided experience that turns "I worked 3 years at bank X migrating monolith → microservices, hit 50k TPS, won an internal award" into structured `Story` rows the user actually keeps.

This is the **gateway feature for ICP-A** (the developer / candidate side of the platform) and is one of the three strategic wedges (per `vault/.../2026-05-06-positioning-icp-narrative.md` §3.1). Without it, every other developer-side feature has the same cold-start problem.

---

## 2. ICP fit

- **Primary persona:** Professional (developer, mid-to-senior, Brazil-based first, US-EU remote second)
- **Wedge:** D1 — Story Mining Coach, gateway for the ICP-A funnel
- **Adjacent personas affected later:** Recruiter (consumes richer Stories via masked search), Visitor (sees richer public profiles)
- **Not in scope this spec:** Company Admin, Platform Admin

The success of this feature is **the precondition for ICP-A retention.** A dev who lands on Interview Me and sees "fill 4 empty fields about your job" bounces. A dev who lands and is asked "what are you most proud of in your last 3 jobs?" engages and produces structured data we can mine forever after.

---

## 3. Personas affected

| Persona            | Touch level                                              |
| ------------------ | -------------------------------------------------------- |
| Professional       | Primary — uses Story Coach to populate Stories           |
| Recruiter          | Indirect — sees richer Stories in masked search later    |
| Visitor            | Indirect — sees richer public profile pages              |
| Company Admin      | Out of scope                                             |
| Platform Admin     | Out of scope                                             |

---

## 4. User stories

Priority: **P1** = must ship in v0.5; **P2** = nice-to-have in v0.5; **P3** = explicitly v1.0 follow-up.

| ID    | Priority | Story                                                                                                                                                                            |
| ----- | -------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| US-1  | P1       | As a Professional with no Stories yet, I want a guided welcome that explains what Story Coach does and offers to start, so that I'm not staring at an empty form.                |
| US-2  | P1       | As a Professional, I want the Coach to ask me one focused question at a time (Situation → Task → Action → Result → Metrics), so that I can answer naturally without thinking "STAR". |
| US-3  | P1       | As a Professional, I want to attach the Story to one of my existing `ExperienceProject` entries (or create a new one inline), so that the Story is anchored in real work history. |
| US-4  | P1       | As a Professional, I want to review the Coach-collected fields in a structured editable form before saving, so that I keep the wording I want.                                  |
| US-5  | P1       | As a Professional, I want to abandon a Coach session and resume later from where I left off, so that I'm not forced to finish in one sitting.                                   |
| US-6  | P2       | As a Professional, I want to start a new Story Coach session with one click from my Stories list page, so that the entry point is obvious.                                      |
| US-7  | P2       | As a Professional, I want progress feedback ("3 of 5 questions answered") inside the chat, so that I know how close I am to done.                                                |
| US-8  | P3 (v1.0)| As a Professional, I want the Coach to auto-extract STAR fields from a free-form paragraph I paste, so that I don't have to answer 5 questions if I already wrote it once.       |
| US-9  | P3 (v1.0)| As a Professional, I want the Coach to score the Story (clarity / specificity / metric strength) and suggest rewrites, so that my final Stories are recruiter-ready.             |

---

## 5. Acceptance criteria

Each AC maps to one or more user stories. Format: Given / When / Then.

### AC-1 — Welcome state (US-1)

- **Given** a Professional with zero `Story` rows in their tenant
- **When** they navigate to `/interviewme-app/story-coach`
- **Then** they see a welcome card explaining what Story Coach does, a "Start my first Story" primary button, and a "Skip — go to manual form" secondary link.

### AC-2 — Guided question flow (US-2)

- **Given** a Professional in an active `STORY_COACH` session
- **When** they answer the Situation question
- **Then** the next message in the chat is the Task question, and so on through Action, Result, Metrics — one question at a time, in order, with no field skipping enforced.

### AC-3 — Project anchoring (US-3)

- **Given** the Coach has reached the project-anchor step
- **When** the Professional has at least one `ExperienceProject`
- **Then** they see a picker listing their existing projects, plus a "Create new project" inline option that opens a minimal form (title, company, role, dates).
- **And** the resulting `Story.experience_project_id` is populated before save.

### AC-4 — Review screen (US-4)

- **Given** the Coach has collected all 5 STAR + metrics answers
- **When** the Professional reaches the review step
- **Then** they see all five fields pre-filled in editable text inputs, plus the linked `ExperienceProject`, plus a "Save Story" primary button and "Back" secondary button.

### AC-5 — Save and persistence (US-4)

- **Given** the Professional clicks "Save Story" on the review screen
- **When** the request succeeds
- **Then** a new `Story` row is created in their tenant with `tenant_id`, `experience_project_id`, all four STAR fields, optional `metrics` jsonb, `visibility = 'private'`, and the `STORY_COACH` `ChatSession` is marked `COMPLETED`.

### AC-6 — Resume session (US-5)

- **Given** a Professional with an `ACTIVE` `STORY_COACH` session and partial answers
- **When** they revisit `/interviewme-app/story-coach`
- **Then** the chat reloads the prior `chat_messages` and resumes at the next unanswered step.

### AC-7 — Tenant isolation (constitution principle 4)

- **Given** Professional A and Professional B in different tenants
- **When** A queries `GET /api/v1/story-coach/sessions/{id}` for B's session id
- **Then** the response is `404 Not Found` (not 403 — never leak existence) and no row is loaded across tenants.

### AC-8 — One Story Coach session at a time (US-5, US-6)

- **Given** a Professional with an `ACTIVE` `STORY_COACH` session
- **When** they click "Start new Story" from the Stories list page
- **Then** the existing session resumes (no duplicate session is created).

### AC-9 — i18n parity

- **Given** the user has `pt-BR` locale active
- **When** any Story Coach screen or chat message renders
- **Then** every visible string resolves from the `storyCoach` i18n namespace in pt-BR, with no English fallback strings showing.

### AC-10 — Subpath routing

- All frontend routes use `import.meta.env.BASE_URL`. No hard-coded `/story-coach`. Direct nav to `https://dev-apps.fhgomes.com/interviewme-app/story-coach` works.

---

## 6. Surface area

### 6.1 Backend endpoints (new — all under `/api/v1/story-coach/`)

| Method | Path                                          | Auth                       | Purpose                                                            |
| ------ | --------------------------------------------- | -------------------------- | ------------------------------------------------------------------ |
| POST   | `/api/v1/story-coach/sessions`                | JWT, role PROFESSIONAL     | Start (or resume) a `STORY_COACH` session for current user.        |
| GET    | `/api/v1/story-coach/sessions/active`         | JWT, role PROFESSIONAL     | Returns the active session if one exists, else 404.                |
| GET    | `/api/v1/story-coach/sessions/{id}`           | JWT, role PROFESSIONAL     | Get session + messages. Tenant gate enforced.                      |
| POST   | `/api/v1/story-coach/sessions/{id}/messages`  | JWT, role PROFESSIONAL     | Submit user answer; server returns next coach question.            |
| POST   | `/api/v1/story-coach/sessions/{id}/finalize`  | JWT, role PROFESSIONAL     | Body = reviewed STAR fields + project ref. Creates `Story`, marks session COMPLETED. |
| POST   | `/api/v1/story-coach/sessions/{id}/abandon`   | JWT, role PROFESSIONAL     | Marks session ABANDONED.                                            |

All endpoints: tenant gate per `AGENTS.md` (role check + explicit `tenantId == user.tenantId` in service layer). All write methods `@Transactional`. All read methods `@Transactional(readOnly = true)`.

### 6.2 Backend code — new and modified

- **NEW:** `ai-chat/.../StoryCoachController.java`, `StoryCoachService.java`, `StoryCoachStateMachine.java` (deterministic step engine for v0.5 — no LLM), `StoryCoachSessionDto.java`, `StoryCoachMessageDto.java`, `StoryCoachFinalizeRequest.java`
- **MODIFIED:** `ai-chat/.../model/ChatSession.java` — add `sessionType` enum column (`STORY_COACH`, `JOB_FIT`, default `JOB_FIT` for backfill)
- **NEW:** `ai-chat/.../model/ChatSessionType.java` enum
- **REUSED:** `Story`, `ExperienceProject`, `chat_messages` table, `StoryService.create(...)`, `ExperienceProjectService.create(...)`

### 6.3 Frontend pages / components (new)

- `frontend/src/pages/storyCoach/StoryCoachPage.tsx` — chat layout, full page
- `frontend/src/components/storyCoach/StoryCoachChat.tsx` — chat transcript + input
- `frontend/src/components/storyCoach/StoryCoachWelcome.tsx` — empty-state welcome card
- `frontend/src/components/storyCoach/StoryCoachReview.tsx` — final review form
- `frontend/src/components/storyCoach/ProjectAnchorPicker.tsx` — pick existing or create new `ExperienceProject`
- `frontend/src/api/storyCoachApi.ts` — typed client
- `frontend/src/hooks/useStoryCoachSession.ts` — React Query wrapper
- **MODIFIED:** `frontend/src/App.tsx` — add `/story-coach` route under existing authenticated layout
- **MODIFIED:** `frontend/src/pages/profile/StoriesPage.tsx` (or equivalent) — add "Start with Coach" CTA

### 6.4 DB schema deltas

- Migration `yyyyMMddHHmmss-add-chat-session-type.xml` — add `chat_session.session_type VARCHAR(20) NOT NULL DEFAULT 'JOB_FIT'`, plus index on `(tenant_id, profile_id, session_type, status)` for the active-session lookup.
- No new tables. `chat_messages` is reused as-is. `story` and `experience_project` are reused as-is.

### 6.5 i18n namespaces

- New namespace `storyCoach` in both `frontend/src/i18n/locales/en/storyCoach.json` and `pt-BR/storyCoach.json`. Keys cover: welcome copy, the 5 coach questions, review form labels, save/abandon buttons, error toasts.

### 6.6 E2E test cases (in `e2e/`)

- `e2e/tests/storyCoach.spec.ts` — new file. Cases:
  1. New user → welcome card → start session → answer 5 questions → review → save → Story appears in Stories list
  2. Resume mid-session — partial answers persist on reload
  3. Abandon session — clicking "Start new" twice does not create duplicates (AC-8)
  4. Tenant isolation — session id of tenant A returns 404 for tenant B (API-level test)
  5. i18n parity — pt-BR locale shows zero English strings on Story Coach page

---

## 7. Success metrics

| Metric                                                                                                                 | Baseline (today) | Target (90 days post-ship) |
| ---------------------------------------------------------------------------------------------------------------------- | ---------------- | -------------------------- |
| % of new Professional signups who reach **≥1 saved Story** within their **first session**                              | est. <10%        | **>50%**                   |
| % of new Professional signups who reach **≥5 saved Stories** within **14 days**                                        | est. <10%        | **>40%**                   |
| Median time from Story Coach session start → first saved Story                                                         | n/a              | **< 6 minutes**            |
| Story Coach session abandonment rate (started but not finalized within 7 days)                                         | n/a              | **< 35%**                  |
| Stories per active Professional per week (rolling 4-week avg)                                                          | est. < 0.3       | **> 1.0**                  |

Instrumentation: emit analytics events `story_coach.session_started`, `.question_answered`, `.session_finalized`, `.session_abandoned` via the existing analytics path (whatever `JobFitChatService` uses today — to confirm in plan.md).

---

## 8. Out of scope (v0.5 explicitly excludes)

1. **LLM-based extraction** of STAR fields from a free paragraph. v0.5 is deterministic state machine only — server returns the next canned question; user types each answer separately. (US-8 is v1.0.)
2. **AI quality scoring / rewrite suggestions.** v0.5 saves the user's wording as-is. (US-9 is v1.0.)
3. **Skill auto-tagging** from Story text. v0.5 does not write `story_skill` rows. User can add skills later via existing Story edit flow.
4. **Voice / audio input.** Text only.
5. **Multi-Story batch import.** One Story per session.
6. **Public sharing** of Stories produced by Coach. Default `visibility = 'private'` is set on save; the existing Stories edit page handles publishing.
7. **Recruiter-side surfacing** of Coach-produced Stories (handled by existing masked-search infra; no changes here).
8. **Mobile-specific UX optimization.** Page must render correctly on mobile but no dedicated mobile-only flow.
9. **Coach prompt customization per company / branding.** v0.5 has one fixed question script in en + pt-BR.
10. **Cost tracking line items** for Coach LLM calls — there are no LLM calls in v0.5.

---

## 9. Open questions for Fernando

1. **Question script wording.** Do you want to author the 5 canned questions (en + pt-BR) yourself, or should the planner draft them and you review? Recommendation: planner drafts, you redline.
2. **Project-anchor UX when user has zero ExperienceProjects.** Should Story Coach force inline project creation as step 0, or let the user save a Story without a project (nullable FK migration)? Recommendation: force inline creation — keeping the FK non-null protects every downstream feature. Confirm.
3. **Resume policy on stale sessions.** If a session has been `ACTIVE` for >14 days untouched, do we auto-abandon it on next visit, or always resume? Recommendation: auto-abandon after 14 days of inactivity, prompt user to start fresh. Confirm.
4. **Analytics sink.** Do we already emit events to a sink today (Mixpanel / PostHog / internal table)? If "no", success metrics need a follow-up spec for the analytics layer. Flag for plan.md.
5. **No new ADR is required for v0.5** (all decisions reuse existing patterns). v1.0 LLM extractor will need an ADR — flagged here, to be written in the v1.0 follow-up spec.
