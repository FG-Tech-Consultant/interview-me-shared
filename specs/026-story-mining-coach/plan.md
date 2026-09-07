# Plan 026 — Story Mining Coach

Companion to `spec.md`. v0.5 = deterministic state-machine chat over reused entities. v1.0 (LLM extractor + score) is split out in `tasks.md` Phase 4.

---

## 1. Module map

### Backend (Gradle multi-module)

| Module     | Role in this feature                                                                                              |
| ---------- | ----------------------------------------------------------------------------------------------------------------- |
| `ai-chat`  | **Primary.** New `StoryCoachController`, `StoryCoachService`, `StoryCoachStateMachine`. Modify `ChatSession` to add `sessionType`. |
| `backend`  | Reuse `StoryService`, `ExperienceProjectService` from existing profile package. No structural changes.            |
| `sboot`    | Liquibase changelog: one new XML migration file added under `sboot/src/main/resources/db/changelog/`.              |
| `common`   | No changes.                                                                                                       |
| `billing`  | No changes (no LLM cost in v0.5).                                                                                 |
| `frontend` | New `pages/storyCoach/` + `components/storyCoach/` + `api/storyCoachApi.ts` + `hooks/useStoryCoachSession.ts` + i18n. |

### Frontend folder layout

```
frontend/src/
  api/storyCoachApi.ts                            (new)
  hooks/useStoryCoachSession.ts                   (new)
  pages/storyCoach/StoryCoachPage.tsx             (new)
  components/storyCoach/
    StoryCoachWelcome.tsx                         (new)
    StoryCoachChat.tsx                            (new)
    StoryCoachReview.tsx                          (new)
    ProjectAnchorPicker.tsx                       (new)
  i18n/locales/en/storyCoach.json                 (new)
  i18n/locales/pt-BR/storyCoach.json              (new)
  App.tsx                                         (modify — add route)
  pages/profile/StoriesPage.tsx                   (modify — add CTA)
```

---

## 2. Pseudo-schema (entities — what exists vs. what we add)

### Existing — reused unchanged

```
story (existing)
  id, tenant_id, experience_project_id, title,
  situation, task, action, result,
  metrics jsonb, visibility, created_at, updated_at, deleted_at, version

experience_project (existing)
  id, tenant_id, ... (existing fields)

chat_session (existing — ONE column added)
  id, tenant_id, profile_id, session_token,
  status (ACTIVE | COMPLETED | ABANDONED),
  started_at, last_message_at, message_count, metadata jsonb,
  created_at, updated_at
  + session_type VARCHAR(20) NOT NULL DEFAULT 'JOB_FIT'   ← NEW

chat_messages (existing — reused unchanged, FK to chat_session.id)
```

### New — `ChatSessionType` enum

```
enum ChatSessionType { JOB_FIT, STORY_COACH }
```

`STORY_COACH` is a NEW value; `JOB_FIT` is the existing-behavior default for backfill.

### State machine (in-memory, no new table)

`StoryCoachStateMachine` advances through ordered steps using `chat_messages` count + a small `metadata` jsonb on the session for "current step" + collected partial answers. **No extra table.** v1.0 may revisit if we need richer per-step state.

```
Steps: WELCOME → SITUATION → TASK → ACTION → RESULT → METRICS → PROJECT_ANCHOR → REVIEW → DONE
```

---

## 3. API contracts (sketch — not OpenAPI)

All under `/api/v1/story-coach`. All require JWT, role `PROFESSIONAL`. All apply tenant gate per `AGENTS.md`.

### POST `/api/v1/story-coach/sessions`

- Request: empty body (or `{ "resume": true }` — server picks active session if present).
- Response 200: `{ sessionId, sessionToken, currentStep, messages: [...] }`.
- Behavior: idempotent — if active `STORY_COACH` session exists for `(tenantId, profileId)`, return it.

### GET `/api/v1/story-coach/sessions/active`

- Response 200: same shape as above. Response 404: no active session.

### GET `/api/v1/story-coach/sessions/{id}`

- Response 200: full session + ordered messages. Response 404 on tenant mismatch (do not 403, do not leak existence).

### POST `/api/v1/story-coach/sessions/{id}/messages`

- Request: `{ "content": "<user answer>" }`
- Response 200: `{ nextStep, coachMessage: { role: 'assistant', content, createdAt }, currentStep }`
- Behavior: persists user message, advances state machine, persists coach reply, returns coach reply.

### POST `/api/v1/story-coach/sessions/{id}/finalize`

- Request:
  ```
  {
    "title": "...",
    "situation": "...",
    "task": "...",
    "action": "...",
    "result": "...",
    "metrics": { "tps": 50000 } | null,
    "experienceProjectId": 42        // OR
    "newExperienceProject": { title, company, role, startDate, endDate }
  }
  ```
- Response 201: `{ storyId }`. Marks session `COMPLETED`.
- Behavior: single transactional write — optionally create `ExperienceProject`, then create `Story`, then update session.

### POST `/api/v1/story-coach/sessions/{id}/abandon`

- Response 204. Marks session `ABANDONED`.

---

## 4. Frontend route + component tree

### Route (added to `App.tsx`)

```
<Route path="story-coach" element={<RequireAuth role="PROFESSIONAL"><StoryCoachPage /></RequireAuth>} />
```

(Path is **relative** — React Router `basename="/interviewme-app"` already handles subpath.)

### Component tree

```
StoryCoachPage
├── if (no active session && stories.length === 0) → StoryCoachWelcome
├── else → StoryCoachChat
│   ├── transcript (ordered chat_messages)
│   ├── input (text area + send button OR rendered ProjectAnchorPicker on PROJECT_ANCHOR step)
│   └── progress indicator ("Step 3 of 5")
└── on REVIEW step → StoryCoachReview
    └── editable form for all 5 fields + project link → "Save Story" → POST /finalize
```

`useStoryCoachSession` (React Query) owns: fetch active session, send message mutation, finalize mutation, abandon mutation. Cache key: `['storyCoach', 'session', sessionId]`.

---

## 5. Tenant / security gate per endpoint

Every endpoint in `StoryCoachService` does:

```java
ChatSession s = repo.findById(id).orElseThrow(NotFoundException::new);
if (!s.getTenantId().equals(currentUser.getTenantId()))
    throw new NotFoundException();   // never 403 — do not leak existence
if (!s.getProfileId().equals(currentUser.getProfileId()))
    throw new NotFoundException();
```

Plus controller-level `@PreAuthorize("hasRole('PROFESSIONAL')")`. Pattern matches `LeadsService.updateStatus` per `AGENTS.md`.

`@Transactional(readOnly = true)` on GETs. `@Transactional` on writes. No nested-transaction rollback wrapping (per `AGENTS.md`).

---

## 6. ADR needed?

**No new ADR for v0.5.** All decisions reuse existing patterns:

- Tenant gate — established in `LeadsService`
- Chat session model — established in `JobFit` chat
- Liquibase migration format — covered by `liquibase-guidelines.md`
- React Query + i18n — established across the frontend

**v1.0 (LLM extractor + scoring) WILL need an ADR** covering: prompt template versioning, cost-tracking integration, structured-output validation, fallback-to-deterministic on LLM failure. Flagged in `tasks.md` Phase 4 — to be written when v1.0 spec lands.

---

## 7. Risks / dependencies

- **Risk:** `ExperienceProject.experienceProjectId` is non-null on `Story`. If user has zero projects, we MUST resolve via inline create. Already accounted for in `ProjectAnchorPicker`.
- **Risk:** Concurrent active sessions — guarded by uniqueness check `(tenantId, profileId, sessionType, status='ACTIVE')` in service layer (no DB unique index needed; race window negligible since one user one tab).
- **Dependency:** Existing `StoryService.create(...)` signature — confirm at scaffold time (Task T-005).
- **Dependency:** Auth/role enforcement — already in place. **No auth/JWK/OAuth changes** in this spec (per hard constraint).
