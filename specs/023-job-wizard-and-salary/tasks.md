# Tasks 023 — Job Creation Wizard + Seed Context + Salary Suggestion (Wave 31)

**Spec:** [spec.md](./spec.md) · **Plan:** [plan.md](./plan.md)
**Wave target:** 31 · **Estimated wall-clock:** ~14 h (excluding PROD deploy approval window)

Phases run roughly in order. Phase 1 (salary endpoint), Phase 2 (ai-generate extension), and Phase 3 (schema) are independent and can run in parallel agents. Phase 4 (frontend wizard) depends on all three. Phase 5 (tests) runs in parallel with Phase 4. Phase 6 (deploy) is sequential and last.

Complexity legend — **S** ≤ 30 min · **M** 30-90 min · **L** > 90 min.

Parallelism legend — `[P]` = parallel-safe with peers in the same phase · `[S]` = sequential.

---

## Phase 0 — Foundation (~1.5 h, parallel-safe)

### T0.1 Add Caffeine dependency check `[P]`
- **Complexity:** S
- **Files touched:** `src/backend/build.gradle.kts` (verify `com.github.ben-manes.caffeine:caffeine` is present; Spring Boot 4.x ships it transitively via `spring-boot-starter-cache`, but confirm).
- **Dependencies:** none
- **Done when:** `./gradlew :backend:dependencies --configuration runtimeClasspath | grep caffeine` lists Caffeine.

### T0.2 Author `IsoCurrency` validator `[P]`
- **Complexity:** S
- **Files touched:** `src/backend/src/main/java/com/interviewme/salary/validation/IsoCurrency.java` (NEW).
- **Dependencies:** none
- **Steps:** static `Set<String>` from `Currency.getAvailableCurrencies()`; method `isValid(String)`.
- **Done when:** unit test `IsoCurrencyTest` passes for "USD", "BRL", "EUR" (true) and "XYZ", null (false).

### T0.3 Author `SalaryBoundsValidator` `[P]`
- **Complexity:** S
- **Files touched:**
  - `src/backend/src/main/java/com/interviewme/salary/validation/SalaryBoundsValidator.java` (NEW)
  - `src/sboot/src/main/resources/application.yml` (APPEND `salary.sanity-ceiling.*` block per plan §5.5)
- **Dependencies:** none
- **Steps:** `@Component`; `@Value("#{...}")` map injection; method `boolean withinSanity(int max, String iso2)`.
- **Done when:** unit test passes for BR ceiling=200000, US ceiling=80000, default fallback for unknown.

### T0.4 Author `SalaryCacheConfig` Caffeine bean `[P]`
- **Complexity:** S
- **Files touched:** `src/backend/src/main/java/com/interviewme/salary/config/SalaryCacheConfig.java` (NEW).
- **Dependencies:** T0.1
- **Steps:** copy plan §5.2 verbatim.
- **Done when:** Spring context starts; bean `salarySuggestionCache` is injectable.

### T0.5 Author LLM prompt template constants `[P]`
- **Complexity:** S
- **Files touched:** `src/backend/src/main/java/com/interviewme/salary/service/SalaryPrompts.java` (NEW — small constants holder).
- **Dependencies:** none
- **Done when:** holds `SYSTEM_PROMPT`, `USER_TEMPLATE`, `PROMPT_VERSION="v1"` constants per plan §3.3.

---

## Phase 1 — Backend salary endpoint (~3 h, sequential within phase, parallel with P2/P3)

### T1.1 Create `SalarySuggestRequest` + `SalarySuggestion` DTOs `[S]`
- **Complexity:** S
- **Files touched:**
  - `src/backend/src/main/java/com/interviewme/salary/dto/SalarySuggestRequest.java` (NEW)
  - `src/backend/src/main/java/com/interviewme/salary/dto/SalarySuggestion.java` (NEW — record + nested `Source` enum: LLM, FALLBACK, INTERNAL_BENCHMARK)
- **Dependencies:** T0.2
- **Steps:** copy spec §6.2 verbatim.

### T1.2 Implement `SalarySuggestionService` `[S]`
- **Complexity:** L
- **Files touched:** `src/backend/src/main/java/com/interviewme/salary/service/SalarySuggestionService.java` (NEW, ≤ 200 lines).
- **Dependencies:** T0.4, T0.5, T1.1, T0.2, T0.3
- **Steps:**
  1. Constructor inject: `LlmRouterService`, `ByokAwareLlmRouter`, `UserLlmConfigService` (read-only, to detect BYOK presence), `Cache<String, SalarySuggestion> salarySuggestionCache`, `IsoCurrency`, `SalaryBoundsValidator`.
  2. Public `@Transactional(readOnly=true) suggest(Long tenantId, Long userId, SalarySuggestRequest req)`:
     - If user has BYOK, skip cache; else `cache.getIfPresent(key)` → if hit, return with `fromCache=true`.
     - Build prompt via `SalaryPrompts.userTemplate(req)`.
     - Call BYOK or platform router (mirror `JobPostingAiService` dual-path).
     - Parse JSON response; on parse fail → `FALLBACK`.
     - Validate bounds (`min>0 && max>min && max<10*min && IsoCurrency.isValid(currency) && SalaryBoundsValidator.withinSanity(max, iso2)`); on fail → `FALLBACK`.
     - Cache only on `LLM` source AND non-BYOK path.
     - Return.
  3. Private helpers: `cacheKey(req)`, `parseLlmJson(String)`, `validateBounds(SalarySuggestion, String iso2)`, `fallback(reason)`.
- **Done when:** all unit tests in T5.1 pass.

### T1.3 Implement `SalarySuggestionController` `[S]`
- **Complexity:** S
- **Files touched:** `src/backend/src/main/java/com/interviewme/salary/controller/SalarySuggestionController.java` (NEW).
- **Dependencies:** T1.2
- **Steps:**
  - `@RestController @RequestMapping("/api/v1/jobs")`.
  - `@PostMapping("/suggest-salary") @PreAuthorize("hasRole('COMPANY_ADMIN')") @Transactional(readOnly=true)`.
  - Extract `User` from `Authentication`; pass `tenantId, userId, request` to service.
  - Return `ResponseEntity.ok(suggestion)`.
- **Done when:** integration test T5.2 round-trips successfully.

---

## Phase 2 — Backend ai-generate extension (~2 h, sequential, parallel with P1/P3)

### T2.1 Extend `AiJobDescriptionRequest` record `[S]`
- **Complexity:** S
- **Files touched:** `src/backend/src/main/java/com/interviewme/dto/job/AiJobDescriptionRequest.java`.
- **Dependencies:** none
- **Steps:** add 8 fields per spec §6.3, with `@Size(max=2000)` on `seedContext`, `@Pattern(regexp="[A-Z]{2}")` on `countryIso2`, `@Pattern(regexp="[A-Z]{3}")` on `salaryCurrency`. Keep all existing fields unchanged.

### T2.2 Extend `JobPostingAiService.buildSystemPrompt()` `[S]`
- **Complexity:** S
- **Files touched:** `src/backend/src/main/java/com/interviewme/service/JobPostingAiService.java`.
- **Dependencies:** none
- **Steps:** append the injection-guard instruction string per plan §5.3.

### T2.3 Extend `JobPostingAiService.buildUserMessage()` + add `sanitizeSeedContext()` `[S]`
- **Complexity:** M
- **Files touched:** same file as T2.2.
- **Dependencies:** T2.1
- **Steps:**
  - When `request.seedContext()` non-blank, sanitize and wrap in `[USER_CONTEXT_BEGIN]...[USER_CONTEXT_END]` markers.
  - When `roleFamily / seniority / countryIso2 / salaryMin / salaryMax / salaryCurrency` are present, append structured `Role family: ... / Seniority: ... / Location: ... / Salary band (recruiter-set): ...` lines.
  - Add private `sanitizeSeedContext(String)` lowercasing literal marker tokens.
- **Done when:** unit test T5.3 asserts markers present and sanitization works.

### T2.4 Add `application/problem+json` 400 handler for `context_too_long` `[S]`
- **Complexity:** S
- **Files touched:** `src/backend/src/main/java/com/interviewme/exception/GlobalExceptionHandler.java` (find existing or check for it; add `MethodArgumentNotValidException` handler if missing — most projects already have one).
- **Dependencies:** T2.1
- **Steps:** when validation fails on `seedContext` length, ensure response is `application/problem+json` with `{ "code": "context_too_long", "limit": 2000 }`. May already be covered by existing infra — verify, then extend if needed.
- **Done when:** integration test T5.2 (2001-char seed) returns 400 with the documented body.

---

## Phase 3 — Schema migration (~30 min, sequential)

### T3.1 Author Liquibase migration `[S]`
- **Complexity:** S
- **Files touched:**
  - `src/sboot/src/main/resources/db/changelog/YYYYMMDDHHMMSS-add-job-posting-wizard-fields.xml` (NEW — generate timestamp via `date +"%Y%m%d%H%M%S"`).
  - `src/sboot/src/main/resources/db/changelog/db.changelog-master.yaml` (APPEND `include` line in chronological order — must come AFTER any timestamps from Wave 30 if Wave 30 has merged).
- **Dependencies:** none
- **Steps:** copy plan §4 XML verbatim; substitute timestamp; append include.
- **Done when:** `./gradlew :sboot:bootJar -x test` builds; `cd others/docker && docker compose up -d` on DEV applies the changeset without error.

### T3.2 Update `JobPosting` entity `[S]`
- **Complexity:** S
- **Files touched:** `src/backend/src/main/java/com/interviewme/model/JobPosting.java`.
- **Dependencies:** T3.1
- **Steps:** add 7 `@Column` fields matching the migration. `salary_publish` Boolean primitive default `true` via field initializer.

### T3.3 Update `JobPostingDto` + Create/Update request DTOs `[S]`
- **Complexity:** S
- **Files touched:**
  - `src/backend/src/main/java/com/interviewme/dto/job/JobPostingDto.java`
  - `src/backend/src/main/java/com/interviewme/dto/job/CreateJobPostingRequest.java`
  - `src/backend/src/main/java/com/interviewme/dto/job/UpdateJobPostingRequest.java`
  - `src/frontend/src/types/jobPosting.ts`
- **Dependencies:** T3.2
- **Steps:** add `roleFamily`, `seniority`, `salaryCurrency`, `salaryMin`, `salaryMax`, `salaryPublish` (NOT `seedContext` — UI does not write it in v1). TS types mirror.

### T3.4 Update `JobPostingService.create / update` to write structured salary `[S]`
- **Complexity:** M
- **Files touched:** `src/backend/src/main/java/com/interviewme/service/JobPostingService.java`.
- **Dependencies:** T3.2, T3.3
- **Steps:**
  - When `salaryMin && salaryMax && salaryCurrency` are all set, format derived `salary_range` as e.g. `"BRL 15,000 – 22,000 / month"` (helper `formatSalaryRange(min, max, currency)`).
  - When `salaryPublish=false`, still persist values; the public-page rendering layer will hide them based on the flag (frontend concern, not backend).

### T3.5 Public job page hides band when `salaryPublish=false` `[S]`
- **Complexity:** S
- **Files touched:** `src/frontend/src/pages/PublicJobPage.tsx` (or wherever salary is rendered today).
- **Dependencies:** T3.3
- **Steps:** add conditional `{job.salaryPublish !== false && job.salaryRange && (...)}`. Default-on (true) so existing rows without the flag still render.

---

## Phase 4 — Frontend wizard (~5 h, after P1+P2+P3)

### T4.1 Author shared wizard types + API client extensions `[S]`
- **Complexity:** S
- **Files touched:**
  - `src/frontend/src/types/jobPosting.ts` (already touched in T3.3 — add `SalarySuggestRequest`, `SalarySuggestion`, extended `AiJobDescriptionRequest` here).
  - `src/frontend/src/api/jobPostingApi.ts` — add `suggestSalary(req: SalarySuggestRequest): Promise<SalarySuggestion>`. Extend `generateDescription(...)` request type.
- **Dependencies:** T1.3, T2.1, T3.3

### T4.2 Build `SeedContextInput` `[P]` (with T4.3, T4.4, T4.5)
- **Complexity:** M
- **Files touched:** `src/frontend/src/components/job-wizard/SeedContextInput.tsx` (NEW, ~80 lines).
- **Dependencies:** T4.1
- **Behavior:** controlled `<TextField multiline rows={6}>`, `inputProps={{ maxLength: 2000 }}`, char counter under field; warning chip ("Approaching limit") when length ≥ 1800; placeholder copy from i18n.
- **Test-id:** `data-testid="wizard-seed-context"`.

### T4.3 Build `RoleSeniorityPicker` `[P]`
- **Complexity:** M
- **Files touched:** `src/frontend/src/components/job-wizard/RoleSeniorityPicker.tsx` (NEW, ~100 lines).
- **Dependencies:** T4.1
- **Behavior:** MUI `<Select>` for role family (11 options); `<ToggleButtonGroup>` of seniority chips (7 options).
- **Test-ids:** `data-testid="wizard-role-family"`, `data-testid="wizard-seniority-{value}"`.

### T4.4 Build `LocationWorkModelPicker` (Wave 30 conditional) `[P]`
- **Complexity:** M
- **Files touched:** `src/frontend/src/components/job-wizard/LocationWorkModelPicker.tsx` (NEW, ~120 lines).
- **Dependencies:** T4.1
- **Behavior:**
  - Try import `LocationAutocompleteInput` from `'../location/LocationAutocompleteInput'` (Wave 30); if module missing OR `useLocationAutocomplete()` hook errors, fall back to `<TextField label="Location">` and a country `<Select>` (top 30 countries hardcoded list — same one used in `SalaryRangeInput` currency-from-country mapping).
  - Work model `<RadioGroup>`: Remote / Hybrid / On-site.
  - "Open to relocation" `<Switch>`.
- **Output state:** `{ countryIso2, admin1Code, displayLabel, workModel, openToRelocation }`.

### T4.5 Build `SalaryRangeInput` `[P]`
- **Complexity:** L
- **Files touched:** `src/frontend/src/components/job-wizard/SalaryRangeInput.tsx` (NEW, ~150 lines).
- **Dependencies:** T4.1
- **Behavior:**
  - On mount (when `roleFamily / seniority / countryIso2 / workModel` are all set), call `jobPostingApi.suggestSalary(...)` via `useQuery`. Loading skeleton during fetch.
  - On result, pre-fill `min` / `max`. Currency dropdown defaults to `result.currency`.
  - User can edit min/max inline.
  - "Display publicly" `<Checkbox>` defaults to true.
  - "Why this range?" `<Accordion>` with `result.reasoning`.
  - When `result.source === "FALLBACK"`, show `<Alert severity="warning">` "Suggestion unavailable — please enter manually" and DO NOT pre-fill.
  - "Skip salary" link clears the values and proceeds.
- **Test-ids:** `data-testid="wizard-salary-min"`, `data-testid="wizard-salary-max"`, `data-testid="wizard-salary-currency"`, `data-testid="wizard-salary-publish"`.

### T4.6 Build `ReviewAndPublish` `[S]` (after T4.2-T4.5)
- **Complexity:** L
- **Files touched:** `src/frontend/src/components/job-wizard/ReviewAndPublish.tsx` (NEW, ~150 lines).
- **Dependencies:** T4.2-T4.5
- **Behavior:**
  - On mount, call `jobPostingApi.generateDescription(fullWizardState)` → populate `description / requirements / benefits / suggestedSkills / suggestedNiceToHave`.
  - Render inline-editable `TextField multiline` for description / requirements / benefits.
  - Render skill chips (existing pattern from `JobPostingFormPage`).
  - Two buttons: **Publish** (status=ACTIVE) + **Save Draft** (status=DRAFT).
  - On submit, call `jobPostingApi.create(fullPayload)` and navigate to `/company/jobs`.

### T4.7 Build `JobCreateWizard` parent `[S]` (after T4.6)
- **Complexity:** L
- **Files touched:** `src/frontend/src/pages/company/JobCreateWizard.tsx` (NEW, ~250 lines).
- **Dependencies:** T4.2-T4.6
- **Behavior:**
  - `useForm()` with default values; `<FormProvider>`.
  - `useState<number>(0)` for current step (0–4).
  - MUI `<Stepper activeStep={current}>` with 5 steps labeled.
  - Conditional render of step component based on `current`.
  - "Skip" link in each step (`current < 4`): advances without setting any new state.
  - "Skip All & Generate" button on Step 1: jumps directly to Step 4 (review) with defaults.
  - "Back" / "Next" buttons; Next is disabled if step has hard-required fields (none in v1 — all optional).
  - Final step "Publish" button delegates to `ReviewAndPublish`.

### T4.8 Wire `JobPostingFormPage` to wizard for create flow `[S]`
- **Complexity:** S
- **Files touched:** `src/frontend/src/pages/JobPostingFormPage.tsx`.
- **Dependencies:** T4.7
- **Behavior:**
  - When `id` undefined AND `!import.meta.env.VITE_WIZARD_DISABLED`, render `<JobCreateWizard />` and return early.
  - Otherwise, render the existing single-form layout (used for edit and feature-flag fallback).

### T4.9 Add i18n `jobWizard.json` (en + pt-BR) `[P]` (with T4.10)
- **Complexity:** M
- **Files touched:**
  - `src/frontend/src/locales/en/jobWizard.json` (NEW)
  - `src/frontend/src/locales/pt-BR/jobWizard.json` (NEW)
  - `src/frontend/src/i18n.ts` — register namespace.
- **Dependencies:** none
- **Keys (minimum):**
  - `step1.title`, `step1.helper`, `step1.placeholder`, `step1.charCounter`, `step1.warnAt1800`
  - `step2.title`, `step2.roleFamilyLabel`, `step2.seniorityLabel`, `step2.roleFamily.{Backend,Frontend,...}`, `step2.seniority.{Junior,...}`
  - `step3.title`, `step3.locationLabel`, `step3.workModelLabel`, `step3.relocationLabel`
  - `step4.title`, `step4.minLabel`, `step4.maxLabel`, `step4.currencyLabel`, `step4.publishLabel`, `step4.whyAccordion`, `step4.fallbackAlert`, `step4.skipLink`
  - `step5.title`, `step5.publishButton`, `step5.draftButton`
  - `actions.skip`, `actions.skipAll`, `actions.next`, `actions.back`

### T4.10 Extend `jobs.json` (en + pt-BR) `[P]`
- **Complexity:** S
- **Files touched:**
  - `src/frontend/src/locales/en/jobs.json` (EXTEND)
  - `src/frontend/src/locales/pt-BR/jobs.json` (EXTEND)
- **Keys:** `salary.publishToggle`, `salary.hidden`, `salary.currency.{BRL,USD,EUR,GBP,...}` (top 12).

---

## Phase 5 — Tests (~3 h, parallel with P4)

### T5.1 Unit tests for `SalarySuggestionService` `[P]`
- **Complexity:** L
- **Files touched:** `src/backend/src/test/java/com/interviewme/salary/service/SalarySuggestionServiceTest.java` (NEW).
- **Dependencies:** T1.2
- **Cases (per plan §6.1):**
  - happy path / cache hit / out-of-bounds fallback / invalid currency / BYOK active / BYOK fail / cache key isolation.
- **Done when:** all 7 cases pass with `./gradlew :backend:test --tests SalarySuggestionServiceTest`.

### T5.2 Integration test — full HTTP round-trip `[P]`
- **Complexity:** M
- **Files touched:** `src/backend/src/test/java/com/interviewme/salary/SalarySuggestionIntegrationTest.java` (NEW; extends `AbstractIntegrationTest`).
- **Dependencies:** T1.3, T2.4
- **Cases:**
  - AC-2: POST /suggest-salary with happy tuple → 200 + valid response.
  - AC-3: second POST → `fromCache=true`.
  - AC-9: two distinct tuples → two distinct LLM invocations.
  - AC-10: USER role → 403; anonymous → 401.
  - AC-5: POST /ai/generate-description with 2001-char seed → 400 with `application/problem+json` body matching `code: context_too_long`.

### T5.3 Unit test extensions for `JobPostingAiService` `[P]`
- **Complexity:** S
- **Files touched:** `src/backend/src/test/java/com/interviewme/service/JobPostingAiServiceTest.java` (EXTEND or CREATE).
- **Dependencies:** T2.3
- **Cases:** marker wrapping, sanitization, system prompt includes injection guard, 2000-char field captured (validation handled in T5.2).

### T5.4 E2E Page Object — `CompanyJobWizardPage.ts` `[P]`
- **Complexity:** M
- **Files touched:** `interview-me-test-prj/src/pages/CompanyJobWizardPage.ts` (NEW, ≤ 150 lines).
- **Dependencies:** T4.7 (URLs + test-ids stable)
- **Per test-prj constitution:** typed `Locator` properties; methods (no test logic in Page Object); re-exported from `src/pages/index.ts`.

### T5.5 E2E spec — `job-wizard.spec.ts` `[P]`
- **Complexity:** M
- **Files touched:** `interview-me-test-prj/src/tests/jobs/job-wizard.spec.ts` (NEW).
- **Dependencies:** T5.4
- **Scenarios:**
  - **happy_path_5_step** — login as COMPANY_ADMIN (existing fixture), walk wizard, publish, assert canonical job URL.
  - **skip_all_defaults** — login, type title, click "Skip All & Generate", reach review step.
  - **prompt_injection_seed** — login, paste injection seed, generate, assert no `tenant_id` / numeric IDs in description. `test.skip(!llmAvailable, '...')` for graceful degradation.
- **Subpath rule:** all `page.goto('company/jobs/new')` use relative paths per test-prj constitution.

---

## Phase 6 — Deploy (~1 h, sequential)

### T6.1 Bump version `[S]`
- **Complexity:** S
- **Files touched:**
  - `src/gradle.properties` — `appVersion=1.42.0` (MINOR bump from PROD v1.41.x; new feature surface).
  - `src/frontend/package.json` — `"version": "1.42.0"`.
- **Dependencies:** P0–P5 all green.
- **Notes:** if Wave 30 ships before Wave 31, this becomes 1.43.0 (Wave 30 takes 1.42.0). Coordinate via ROADMAP.md before bumping.

### T6.2 Build Docker image `[S]`
- **Complexity:** S
- **Files touched:** none.
- **Steps:** `cd src && bash buildImage.sh`.
- **Done when:** image `interviewme-app:1.42.0` exists in local Docker registry.

### T6.3 Deploy to DEV `[S]`
- **Complexity:** S
- **Files touched:** none.
- **Steps:** `cd src/others/docker && docker compose up -d`.
- **Done when:** DEV container is up; smoke health check passes; new endpoints respond.

### T6.4 DEV smoke `[S]`
- **Complexity:** M
- **Files touched:** none (manual + automated smoke).
- **Steps:**
  - Run `cd interview-me-test-prj && TEST_ENV=dev npx playwright test job-wizard.spec.ts`.
  - Manual login as Sigma demo, walk wizard end-to-end once, publish a job, confirm public URL.
  - Verify `/actuator/metrics/cache.gets?tag=cache:salarySuggestionCache` shows hits/misses after 2 wizard runs.
- **Done when:** all 3 E2E scenarios pass on DEV; manual walk-through publishes a job successfully.

### T6.5 Commit + push `[S]`
- **Complexity:** S
- **Files touched:** all changed files.
- **Steps:** standard commit per `CLAUDE.md` post-change workflow.

### T6.6 Ask Fernando before PROD deploy `[S]`
- **Complexity:** S
- **Files touched:** none.
- **Steps:** explicit user approval required per `CLAUDE.md` post-change workflow rule. After approval: `cd src && docker compose up -d`.

---

## Total task count + phase distribution

| Phase | Tasks | Wall-clock | Parallel-safe |
|---|---|---|---|
| 0 — Foundation | 5 (T0.1–T0.5) | ~1.5 h | All `[P]` |
| 1 — Salary endpoint | 3 (T1.1–T1.3) | ~3 h | Sequential within phase; parallel with P2/P3 |
| 2 — AI-generate extension | 4 (T2.1–T2.4) | ~2 h | Sequential within phase; parallel with P1/P3 |
| 3 — Schema | 5 (T3.1–T3.5) | ~30 min + frontend touch-up | Sequential |
| 4 — Frontend wizard | 10 (T4.1–T4.10) | ~5 h | T4.2–T4.5, T4.9–T4.10 `[P]`; rest `[S]` |
| 5 — Tests | 5 (T5.1–T5.5) | ~3 h | All `[P]`, parallel with P4 |
| 6 — Deploy | 6 (T6.1–T6.6) | ~1 h + PROD approval window | Sequential |
| **TOTAL** | **38 tasks** | **~14 h** | |

---

## Dependency graph (high level)

```
P0 ──┬─→ P1 ───┐
     ├─→ P2 ───┤
     └─→ P3 ───┤
                ├─→ P4 ───┐
P5 (parallel with P4) ────┼─→ P6
                          │
```

P0 unblocks P1, P2, P3 (all parallelizable). P4 needs all of P1+P2+P3 done. P5 runs in parallel with P4 (tests against the backend that P1+P2+P3 produce). P6 is the deploy gate.

---

## Coordination contract

- Before starting Phase 3 (`T3.1`), confirm latest timestamp in `db.changelog-master.yaml` to avoid out-of-order changesets — especially if Wave 30 has merged.
- Before starting Phase 4 (`T4.4`), confirm whether Wave 30 has merged. If yes, `LocationWorkModelPicker` integrates `LocationAutocompleteInput` directly. If no, ship the free-text fallback per AC-11.
- Before T6.1 version bump, check ROADMAP.md and PROD live version. Currently PROD = v1.44.1; Wave 30 will bump to v1.45.0 if shipped first; Wave 31 follows. Pick whichever lane is ready.
- T6.6 (PROD deploy) requires explicit Fernando approval per `CLAUDE.md` Autonomy Rules.
