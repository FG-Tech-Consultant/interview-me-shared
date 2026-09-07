# Tasks 021 — Tech Debt Cleanup (Wave 29)

**Spec:** [spec.md](./spec.md) · **Plan:** [plan.md](./plan.md)
**Wave target:** 29 · **Estimated wall-clock:** ~5 h (excluding PROD deploy)

Phases run roughly in order, but Phase 1 (slug migration) and Phases 2–5 (test fixes) are independent and can run in parallel agents if desired. Phase 6 must come last.

Complexity legend — **S** ≤ 30 min · **M** 30-90 min · **L** > 90 min.

---

## Phase 0 — Inventory & baseline (already mostly done by spec)

### T0.1 Capture baseline test report
- **Complexity:** S
- **Files touched:** none (read-only)
- **Dependencies:** none
- **Steps:**
  1. `cd /var/opt/workspaces/interviewme/src && ./gradlew :backend:test --console=plain 2>&1 | tee /tmp/wave29-baseline.txt`
  2. Confirm tail line reads `411 tests completed, 25 failed, 10 skipped`.
  3. Note wall-clock (used for AC-10 ±10% bound).
- **Done when:** baseline captured; matches the inventory in spec.md §4 part B.

---

## Phase 1 — Slug constraint fix

### T1.1 Author Liquibase migration
- **Complexity:** S
- **Files touched:**
  - `src/sboot/src/main/resources/db/changelog/YYYYMMDDHHMMSS-job-posting-slug-partial-unique.xml` (new — use `date +"%Y%m%d%H%M%S"` and ensure timestamp sorts after `20260506034244`)
  - `src/sboot/src/main/resources/db/changelog/db.changelog-master.yaml` (append include)
- **Dependencies:** none
- **Steps:** copy the XML in plan.md §4 verbatim; substitute timestamp; append include line.
- **Done when:** `./gradlew :sboot:bootJar -x test` builds; `docker compose up -d` on DEV applies all 3 changesets without error.

### T1.2 Add `JobPostingServiceIntegrationTest`
- **Complexity:** S
- **Files touched:** `src/backend/src/test/java/com/interviewme/integration/JobPostingServiceIntegrationTest.java` (new, extends `AbstractIntegrationTest`)
- **Dependencies:** T1.1 deployed to a test DB (or testcontainer migration runs)
- **Test cases:**
  - `softDeleteThenRecreate_succeeds()` — covers AC-6
  - `twoActiveJobs_sameSlug_rejected()` — covers AC-7
- **Done when:** both tests pass against testcontainer Postgres.

### T1.3 Verify schema on DEV
- **Complexity:** S
- **Files touched:** none (verification only)
- **Dependencies:** T1.1, deployed
- **Steps:** `docker exec -it interview-me-dev-postgres psql -U interviewme -d interviewme -c '\d+ job_posting'`. Confirm AC-5 visually.
- **Done when:** index `uq_job_posting_slug_active` present with predicate; old constraint/index gone.

---

## Phase 2 — initializationError fixes (7 classes + 1 re-enable)

### T2.1 Refactor `CoinWalletServiceTest`
- **Complexity:** S
- **Files touched:** `src/backend/src/test/java/com/interviewme/billing/service/CoinWalletServiceTest.java`
- **Dependencies:** none
- **Action:** drop `@SpringBootTest` + `@ActiveProfiles("test")` + `@Transactional`; make class `extends AbstractIntegrationTest`. Adjust imports.
- **Done when:** class no longer reports `initializationError`; tests run (may pass or fail — Phase 4 owns balance-assertion fixes if any leak in).

### T2.2 Refactor `FreeTierServiceTest`
- **Complexity:** S
- **Files touched:** `src/backend/src/test/java/com/interviewme/billing/service/FreeTierServiceTest.java`
- **Dependencies:** none
- **Action:** same pattern as T2.1.

### T2.3 Refactor `AuthControllerTest`
- **Complexity:** S
- **Files touched:** `src/backend/src/test/java/com/interviewme/controller/AuthControllerTest.java`
- **Dependencies:** none
- **Action:** same pattern. If the test uses `MockMvc`, confirm `@AutoConfigureMockMvc` is added (TestApplication already wires the web stack via `@SpringBootApplication`).

### T2.4 Refactor `ProfileControllerTest`
- **Complexity:** S
- **Files touched:** `src/backend/src/test/java/com/interviewme/profile/controller/ProfileControllerTest.java`
- **Dependencies:** none
- **Action:** same pattern.

### T2.5 Refactor `ProfileRepositoryTenantIsolationTest`
- **Complexity:** M (was `@DataJpaTest`, sliced — full Spring context will load more beans)
- **Files touched:** `src/backend/src/test/java/com/interviewme/repository/ProfileRepositoryTenantIsolationTest.java`
- **Dependencies:** none
- **Action:** convert to `extends AbstractIntegrationTest`. Drop `@DataJpaTest` and `TestEntityManager` autowire; replace with direct `EntityManager` from `AbstractIntegrationTest` infra (already provided via PersistenceContext) or `@Autowired` the `ProfileRepository` only and use `@Transactional` rollback.
- **Done when:** test passes against testcontainer Postgres with tenant filter active.

### T2.6 Refactor `EducationServiceTest`
- **Complexity:** S
- **Files touched:** `src/backend/src/test/java/com/interviewme/service/EducationServiceTest.java`
- **Dependencies:** none
- **Action:** same pattern as T2.1.

### T2.7 Refactor `ProfileServiceTest`
- **Complexity:** S
- **Files touched:** `src/backend/src/test/java/com/interviewme/service/ProfileServiceTest.java`
- **Dependencies:** none
- **Action:** same pattern as T2.1.

### T2.8 Re-enable `JobExperienceServiceTest`
- **Complexity:** S
- **Files touched:** `src/backend/src/test/java/com/interviewme/service/JobExperienceServiceTest.java`
- **Dependencies:** Phase 2 pattern proven on at least one of T2.1-T2.7
- **Action:** remove `@Disabled` annotation at line 27; convert class to `extends AbstractIntegrationTest`.
- **Done when:** test class executes; if internal failures emerge, document as a Phase-4 follow-up rather than re-disabling.

---

## Phase 3 — Mockito strict-stubbing cleanup

### T3.1 Fix `LinkedInAnalysisServiceTest` (5 failures)
- **Complexity:** S
- **Files touched:** `src/backend/src/test/java/com/interviewme/service/LinkedInAnalysisServiceTest.java`
- **Dependencies:** none
- **Action:** identify the unused stub causing `UnnecessaryStubbingException` on `throws ProfileNotFoundException for missing profile`; either remove it or move it inside the specific test method that exercises it. Re-run; expect remaining 4 `AssertionError`s on `InvalidPdfException` cases to also clear once the strict-stubbing chain unblocks.
- **Done when:** all 5 cases pass.

### T3.2 Fix `UserSkillServiceTest` (1 failure)
- **Complexity:** S
- **Files touched:** `src/backend/src/test/java/com/interviewme/service/UserSkillServiceTest.java`
- **Dependencies:** none
- **Action:** remove the unused stub from `addSkill > adds skill successfully with defaults` setup; or move it inside the test method.
- **Done when:** case passes.

---

## Phase 4 — Mock NPE / verification mismatches

### T4.1 Fix `SkillServiceTest` (4 NPE failures at L146, L172, L192, L226)
- **Complexity:** M
- **Files touched:** `src/backend/src/test/java/com/interviewme/service/SkillServiceTest.java`
- **Dependencies:** none
- **Action:** read `SkillService.java`; identify which dependency is missing a `@Mock` declaration (likely a service added after the test was written). Add `@Mock` field + `when(...).thenReturn(...)` lines per test path.
- **Done when:** all 4 cases pass.

### T4.2 Fix `PublicProfileServiceTest` (4 mixed failures)
- **Complexity:** M
- **Files touched:** `src/backend/src/test/java/com/interviewme/service/PublicProfileServiceTest.java`
- **Dependencies:** none
- **Action:** read `PublicProfileService.java`; verify whether `incrementViewCount` is called synchronously (test expects it) or moved async. Adjust mock setup + verify targets accordingly. Remove unused stubs flagged by strict-stubbing.
- **Done when:** all 4 cases pass.

### T4.3 Diagnose & fix `CoinWalletIntegrationTest` (4 balance-assertion failures)
- **Complexity:** M
- **Files touched:** `src/backend/src/test/java/com/interviewme/integration/CoinWalletIntegrationTest.java`
- **Dependencies:** Phase 2 may surface or fix this if the same root cause as `CoinWalletServiceTest`
- **Action:** add `TenantContext.setTenantId(tenantId)` in `setUp()` if missing; investigate whether `@Transactional` on test methods is rolling back wallet creation while the service `@Transactional` is committing on a different tx boundary. Likely fix is one or both:
  - Set tenant context explicitly in `setUp`
  - Use `coinWalletRepository.deleteAll()` in `@AfterEach` to enforce isolation
- **Done when:** all 4 balance-assertion cases pass.

---

## Phase 5 — Re-enable `@Disabled` `ChatServiceTest` (optional, mechanical only)

### T5.1 Add `TenantSettingsService` mock + adapt to `completeWithRequest`
- **Complexity:** M (skip if logic-rewriting, do not push)
- **Files touched:** `src/backend/src/test/java/com/interviewme/service/ChatServiceTest.java`
- **Dependencies:** none
- **Action (only if mechanical):**
  - Add `@Mock private TenantSettingsService tenantSettingsService;`
  - Replace `when(llmRouter.complete(...)).thenReturn(...)` with `when(llmRouter.completeWithRequest(...)).thenReturn(LlmCompletionResult.of(...))`
  - Remove the 3 `@Disabled` annotations (lines 94, 149, 248)
- **Bail out if:** the production wiring requires more than mock additions (e.g. assertion targets changed materially). Defer to a separate wave.
- **Done when:** all 3 cases pass, or all 3 remain `@Disabled` with a NEW more-specific reason logged.

---

## Phase 6 — Verify, version bump, deploy, commit

### T6.1 Full backend test run, green
- **Complexity:** S
- **Dependencies:** all of Phase 1-4 (Phase 5 optional)
- **Steps:**
  1. `cd src && ./gradlew :backend:test --console=plain 2>&1 | tee /tmp/wave29-final.txt`
  2. Confirm `0 failed`. Skipped ≤ 4. Wall-clock within ±10% of T0.1 baseline.
  3. Confirm AC-2 (`OAuth2KeyRotationIntegrationTest` 6/6) and AC-3 (`ByokEncryptionIntegrationTest` 9/9) by name in the report.
- **Done when:** all gates green.

### T6.2 Verify no production source touched
- **Complexity:** S
- **Steps:** `git diff main -- src/backend/src/main/java/` returns empty. (AC-8.)
- **Done when:** diff is empty; if not, audit the change and decide per Open Question 2.

### T6.3 Bump version
- **Complexity:** S
- **Files touched:** `src/gradle.properties`, `src/frontend/package.json`
- **Action:** PATCH bump (current PROD `1.43.1` → `1.43.2` or whatever is current after Wave 26 ships). Both files match.

### T6.4 Build + deploy DEV
- **Complexity:** S
- **Steps:**
  1. `cd src && bash buildImage.sh <new-version>`
  2. `cd src/others/docker && docker compose up -d`
  3. Verify Liquibase logs (T1.3).
  4. `/actuator/info` reports new version, `/actuator/health` UP.

### T6.5 E2E smoke against DEV
- **Complexity:** S
- **Steps:** `cd e2e && TEST_ENV=dev npm run test:smoke`. Expect green. (AC-12.)
- **Done when:** smoke passes.

### T6.6 Commit + push
- **Complexity:** S
- **Steps:**
  - Single commit OR split per phase per implementer preference. Title: `chore(tests,db): Wave 29 — tech debt cleanup (slug partial unique + 25 test fixes) (vX.Y.Z)`.
  - Body documents: 25→0 failures, 10→≤4 skipped, slug constraint correction, CONCURRENTLY caveat, no production code change.
  - Push to `main`.

### T6.7 (Conditional) PROD deploy
- **Complexity:** S
- **Dependencies:** Fernando approval
- **Steps:**
  1. `cd src && IM_APP_VERSION=<new-version> docker compose up -d`
  2. Watch logs for `CREATE INDEX CONCURRENTLY` completion.
  3. Verify schema (T1.3 PROD edition).
  4. Smoke `TEST_ENV=prod npm run test:smoke`.
  5. Watch Sentry 1 h — no `duplicate key value violates unique constraint "job_posting_slug_key"`.
- **Done when:** PROD reports new version + green smoke + clean Sentry window.

---

## Task summary

- **Total tasks:** 22 (Phase 0: 1 · Phase 1: 3 · Phase 2: 8 · Phase 3: 2 · Phase 4: 3 · Phase 5: 1 · Phase 6: 7) — Phase 5 optional (so minimum 21).
- **Critical path:** T0.1 → (T1.1 → T1.2 → T1.3) ∥ (T2.1-T2.8 → T3.1, T3.2 → T4.1, T4.2, T4.3) → T6.1 → T6.2 → T6.3 → T6.4 → T6.5 → T6.6 → T6.7.
- **Parallelizable:** Phase 1 fully independent of Phase 2-4. Within Phase 2, T2.1-T2.7 are file-level independent.
