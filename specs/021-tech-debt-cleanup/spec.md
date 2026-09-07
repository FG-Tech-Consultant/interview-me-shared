# Spec 021 — Tech Debt Cleanup (Wave 29)

**Wave target:** 29
**Status:** Draft
**Owner:** im-spec-writer + im-pm
**Source:** Wave 23 audit findings (commit `e7149db`) + im-qa Wave 23 tenant-isolation seed work

## 1. Overview

### Problem
Two distinct, unrelated quality items both block clean CI and discoverable regressions:

1. **`job_posting.slug` UNIQUE is wrong-grain.** The constraint is global. When a job is soft-deleted (`deleted_at IS NOT NULL`) the slug stays "occupied" forever. Recreating a job with the same title raises `org.postgresql.util.PSQLException: duplicate key value violates unique constraint "job_posting_slug_key"` → 500 to the caller. Application code already calls `existsBySlugAndDeletedAtIsNull(slug)` so the *application* believes deleted slugs are reusable; the DB disagrees. Wave 23's E2E seed had to work around it with `unique title` shenanigans.
2. **25 backend integration / unit tests are red.** `./gradlew :backend:test` exits non-zero with `411 tests, 25 failed, 10 skipped`. Until this is green a real new regression is invisible — every future PR sees "25 failures, like always" and ignores it.

### Feature summary
A single combined "stop the bleeding" cleanup wave. Two parts ship together because:
- both are pure debt — no new product behavior;
- they can be reviewed in parallel (independent files);
- one CI-green commit at the end is operationally cleaner than two partial-green ones.

### Target users
- **Developers:** green `./gradlew :backend:test` means new regressions are immediately visible. Faster shipping.
- **Platform:** correct slug semantics → no more "ghost" 500s when a recruiter deletes-then-reposts the same role.
- **Future implementers:** Wave 28 (audit log) needs a healthy test runner before adding integration tests on top of one that's already on fire.

### Non-goals
- No new product functionality. Zero user-visible behavior change beyond "deleted job's title becomes reusable" — which is the contract the application already pretended to honor.
- No refactor of `JobPostingService.generateSlug` beyond confirming it already calls the right repository method (it does — line 138).
- No migration of `Profile.slug` (already partial-unique since changeset `20260228001600`).
- No change to test framework (still JUnit 5 + Mockito + Testcontainers).
- No removal of the 4 currently-skipped tests beyond optionally re-enabling them if the unblock is mechanical.

## 2. Constitution compliance
- **Principle 1 (Simplicity):** fix only — don't refactor.
- **Principle 7 (Database evolution):** every schema change ships as a Liquibase changeset with a `<rollback>`.
- **Principle 9 (Modularity / sboot vs backend split):** backend-module `@SpringBootTest` classes can't discover `@SpringBootApplication` (which lives in sboot). The fix is the same `TestApplication` pattern Wave 22 introduced in `AbstractIntegrationTest`. We standardize on it instead of inventing a second pattern.
- **Principle 10 (Liquibase):** timestamp-based filename, partial unique index in raw `<sql>` (Liquibase has no first-class primitive for partial unique), explicit rollback, master changelog updated.
- **AGENTS.md hard rule (multi-tenancy):** the slug fix preserves tenant filtering — the partial unique index is still global across tenants, exactly as the production code intends today (slugs route public URLs, must be globally unique among live jobs).

## 3. User stories

1. **Recruiter / Company Admin** — As a recruiter, when I post a job titled "Senior Backend Engineer", soft-delete it, and post a new job with the same title the next day, I do **not** get a 500. The API succeeds; the new job gets the same slug if the old one is gone.
2. **Developer** — As a backend engineer, when I run `./gradlew :backend:test` from `src/`, I get `BUILD SUCCESSFUL` with 0 failures so I can see if my change breaks anything.
3. **CI infra** — As CI, I run the same gradle command and exit 0; the next regression is detectable instead of buried.
4. **Future Wave 28 owner (audit log)** — As the implementer of audit log integration tests, I extend `AbstractIntegrationTest` and inherit a working Spring Boot context with no surprises.
5. **Platform admin** — As the operator, when a tenant deletes a high-volume job and reposts it, I don't get paged with `duplicate key` errors in Sentry.
6. **Visitor (anti-impact)** — As a public visitor browsing job postings, my experience is unchanged. Live job slugs are still unique → no two ACTIVE jobs ever collide on a public URL.

## 4. Surface area

### Part A — Slug constraint fix

**Liquibase migration** at `src/sboot/src/main/resources/db/changelog/YYYYMMDDHHMMSS-job-posting-slug-partial-unique.xml`. Three changesets:

1. Drop the auto-generated unique constraint that Liquibase emitted from `<column constraints unique="true"/>`. In Postgres this lands as `job_posting_slug_key` (constraint) backed by `job_posting_slug_key` (index). Use `<sql>ALTER TABLE job_posting DROP CONSTRAINT IF EXISTS job_posting_slug_key</sql>` (and a defensive `DROP INDEX IF EXISTS job_posting_slug_key` on the rollback).
2. Drop the redundant non-unique `idx_job_posting_slug` (created in `20260429213000`) — the new partial unique index supersedes it.
3. Create the new partial unique index `CONCURRENTLY` so PROD's job_posting table (~tens of thousands of rows expected by EOY 2026) doesn't lock against writes during the rebuild:
   ```sql
   CREATE UNIQUE INDEX CONCURRENTLY uq_job_posting_slug_active
       ON job_posting (slug)
       WHERE deleted_at IS NULL;
   ```
   `CONCURRENTLY` requires running outside a transaction; Liquibase supports this via `<changeSet runInTransaction="false">`. Each changeset must be its own runInTransaction=false block when CONCURRENTLY is used; rollback is `DROP INDEX CONCURRENTLY IF EXISTS uq_job_posting_slug_active`.

**No production code change needed** — `JobPostingService.generateSlug` (line 127–143) already loops on `existsBySlugAndDeletedAtIsNull(slug)`, which is the new correct semantics.

**JPA model annotation** — `JobPosting.slug` currently has `@Column(... unique = true)`. We leave the annotation alone because Hibernate's `unique=true` on `@Column` is a hint to the DDL generator only, not a runtime constraint, and we never run with `ddl-auto=create/update` in non-test environments. Removing the annotation would be a no-op and would diverge from the model's documented column shape; keep it for now and document the divergence in the migration's comment block.

### Part B — Test infra cleanup

**B.1 — `initializationError` (7 classes, all same root cause)** — `@SpringBootTest` and `@DataJpaTest` in the backend module cannot find `@SpringBootConfiguration`. Fix: make each one extend `AbstractIntegrationTest` (preferred — gets the testcontainer Postgres for free), or annotate with `@SpringBootTest(classes = AbstractIntegrationTest.TestApplication.class)` if the test was deliberately not container-based.

Confirmed list (from `./gradlew :backend:test 2>&1 | grep initializationError`):
- `com/interviewme/billing/service/CoinWalletServiceTest.java` (`@SpringBootTest`)
- `com/interviewme/billing/service/FreeTierServiceTest.java` (`@SpringBootTest`)
- `com/interviewme/controller/AuthControllerTest.java` (`@SpringBootTest`)
- `com/interviewme/profile/controller/ProfileControllerTest.java` (`@SpringBootTest`)
- `com/interviewme/repository/ProfileRepositoryTenantIsolationTest.java` (`@DataJpaTest`)
- `com/interviewme/service/EducationServiceTest.java` (`@SpringBootTest`)
- `com/interviewme/service/ProfileServiceTest.java` (`@SpringBootTest`)

Plus the existing `@Disabled` due to the same root cause:
- `com/interviewme/service/JobExperienceServiceTest.java` (`@SpringBootTest` — currently `@Disabled` from Wave 23). Re-enable as part of B.1.

**B.2 — `CoinWalletIntegrationTest` (4 failures, AssertionFailedError)** — already extends `AbstractIntegrationTest`, so context boots. The assertions fail on balance values. Root-cause hypothesis: `setUp()` creates a fresh tenant per test but `coinWalletService.getOrCreateWallet` may pull a leftover wallet because `TenantContext` is not set. Verify by tracing `TenantContext.setTenantId(tenantId)` in `setUp()`. Fix is likely a one-liner in `setUp()` or a `@Transactional` rollback assumption mismatch (testcontainer state bleeds across tests because Spring's `@Transactional` rollback only rolls back the test's own transaction, not the wallet creation done inside service `@Transactional` boundaries — investigate, then fix per actual cause).

**B.3 — `LinkedInAnalysisServiceTest` (5 failures, Mockito)** — first failure is `UnnecessaryStubbingException` on `throws ProfileNotFoundException for missing profile`. Remaining four are `AssertionError` on `throws InvalidPdfException for *` cases. The strict-stubbing failure cascades: Mockito's `MockitoExtension` reports the first stub problem, then later tests fail on the same `@BeforeEach` setup. Fix: remove unused stubs in `@BeforeEach`, or split per-test setup into individual stubs. Do **not** apply class-level `LENIENT` strictness — that hides real test smells.

**B.4 — `PublicProfileServiceTest` (4 failures, mixed)** — 2 × `WantedButNotInvoked` + 2 × `UnnecessaryStubbingException`. Same family: stubs declared in `@BeforeEach` that some tests don't exercise, plus `incrementViewCount` invocation expectations don't match current production wiring (the service may have moved view-count increment to an async path). Fix: per-test stub-down + adjust verification target if the call site moved.

**B.5 — `SkillServiceTest` (4 failures, NullPointerException at lines 146, 172, 192, 226)** — test class is plain `@ExtendWith(MockitoExtension.class)`, no Spring. NPE means a mocked dependency returned null where the SUT expected an object. Likely a missing `@Mock private SomeNewDep someNewDep;` after `SkillService` gained a constructor parameter. Fix: read the SUT, add the missing mock + a `when(...).thenReturn(...)` for the path each test exercises.

**B.6 — `UserSkillServiceTest` (1 failure, `UnnecessaryStubbingException` on `addSkill > adds skill successfully with defaults`)** — single stale stub. Remove or move into the test method.

**B.7 — `ChatServiceTest` (3 currently `@Disabled`)** — three nested cases disabled in Wave 23 because `ChatService` now depends on `TenantSettingsService` and calls `llmRouter.completeWithRequest(...)` returning `LlmCompletionResult`. Mechanical fix: add `@Mock TenantSettingsService` + stub `completeWithRequest`. Re-enable as Phase 5 (optional / mechanical only — skip if the rewrite touches assertion logic, since that's beyond "cleanup").

### Out of scope (deferred)

- Migrating `JobPosting`'s soft-delete to the same Hibernate `@SQLDelete` / `@Where` pattern used by `Profile` (Wave 30 candidate).
- Removing `@Column(unique=true)` from `JobPosting.slug` JPA model (cosmetic; no runtime effect under `ddl-auto=validate`).
- Adding a Postgres CHECK constraint on `slug` regex (already enforced application-side).
- Refactoring `AbstractIntegrationTest`'s 14-bean test config into a `@TestConfiguration` (Wave 31 candidate).

## 5. Acceptance criteria

- **AC-1:** `cd src && ./gradlew :backend:test` exits 0. Output reports `0 failed`. Skipped count ≤ 4 (the four currently-skipped tests; we re-enable opportunistically in Phase 5 but never accept more skips than the baseline).
- **AC-2:** `OAuth2KeyRotationIntegrationTest` (Wave 22) — still 6/6 passing after refactor.
- **AC-3:** `ByokEncryptionIntegrationTest` (Wave 24) — still 9/9 passing.
- **AC-4:** All Wave 25 OAuth2 integration tests (PKCE, consent, refresh-token, public-API) — still passing.
- **AC-5:** On a fresh Postgres DB after running migrations, `\d job_posting` shows index `uq_job_posting_slug_active` with predicate `WHERE (deleted_at IS NULL)` and **no** `job_posting_slug_key` constraint or index.
- **AC-6:** Integration test (new, in `JobPostingServiceIntegrationTest` or similar — under Phase 1) — soft-delete a job, then create a second job with the same title; the second create succeeds and resolves to the same generated slug as the first.
- **AC-7:** Integration test (same file) — attempt to insert two **active** rows with identical slug raises a Postgres unique-violation. The first insert wins; the second fails.
- **AC-8:** `git diff main -- src/backend/src/main/java` shows zero lines changed. Production source code is untouched. (Test sources, sboot resources, and gradle.properties are the only diff zones.)
- **AC-9:** All seven Phase-2 fixes route through `AbstractIntegrationTest` or its `TestApplication`. No new `@SpringBootApplication` test class is introduced.
- **AC-10:** CI wall-clock for `:backend:test` is within ±10% of the Wave 25 baseline (currently ~66 s on developer machine; should remain 60-72 s).
- **AC-11:** Migration runs in DEV without table-write blocking. Verify with `pg_stat_activity` during the migration window — `CREATE INDEX CONCURRENTLY` should not show `AccessExclusiveLock` on `job_posting`.
- **AC-12:** Post-deploy smoke E2E (`cd e2e && npm run test:smoke -- --project=no-auth`) — green, no regressions, on DEV.

## 6. Open questions for Fernando (with leans)

1. **Ship as one wave or split slug-fix and test-fix into two?** *Lean: ONE wave (29).* Both are stop-bleeding maintenance, the diff is in completely separate files, and one CI-green commit is operationally cleaner than two partial-green ones.
2. **If a "test fix" surfaces a real production bug (e.g. PublicProfileService has a real NPE-on-edge-case), do we fix it here or split into a follow-up wave?** *Lean: fix it here, but bump version to MINOR (`1.43.x → 1.44.0`) instead of PATCH and call it out in the commit body.* The wave's name becomes "Tech Debt Cleanup + 1 latent fix"; rare but possible.
3. **Re-enable the 3 `@Disabled` `ChatServiceTest` cases?** *Lean: yes, only if the unblock is purely mechanical (add mock, swap method name).* If we'd have to rewrite assertion semantics, defer to a dedicated chat-service test refresh wave.
4. **Version bump.** *Lean: PATCH* (`1.43.x → 1.43.x+1`). No production behavior change; the slug fix's *user-visible* change is "API stops 500-ing in a corner case" — qualifies as bug fix.

## 7. Risks

- **R-1: Slug constraint rebuild on PROD blocks writes.** If PROD job_posting has more than a few thousand rows, recreating the unique index without `CONCURRENTLY` would take an `AccessExclusiveLock` for the duration of the build (potentially seconds-to-minutes). **Mitigation:** use `CREATE UNIQUE INDEX CONCURRENTLY` (Liquibase `runInTransaction="false"` changeset). `CONCURRENTLY` takes longer wall-clock but does not block reads or writes. Caveat: if a concurrent insert violates the new constraint mid-build, the index ends up `INVALID` and must be dropped + retried. Liquibase will report this; document the recovery (drop index, fix the duplicate, rerun migration).
- **R-2: A test "fix" reveals a real production bug.** Phase-2/3/4 mechanically aligns mocks with the SUT. If a SUT has logic that the mock is masking, the fix may surface a real null-deref or wrong call site. **Mitigation:** im-dev is instructed to STOP and report instead of patching production silently. Open question 2 covers the call.
- **R-3: TestApplication refactor materially slows test runtime.** Adding 7 classes to the `AbstractIntegrationTest` testcontainer-Postgres path means 7 classes that previously used `@SpringBootTest` (light) now spin up a Postgres container. **Mitigation:** Spring caches test contexts within a JVM run, so the testcontainer is reused. Net effect should be neutral or slightly faster (one big context vs. seven small ones). AC-10 enforces the ±10% bound; if breached, fall back to per-class context.
- **R-4: Re-enabling `JobExperienceServiceTest` exposes a different latent failure.** When we un-`@Disable` it, the underlying tests may still fail for non-Spring-config reasons. **Mitigation:** treat re-enabling as exploratory; if hidden failures emerge, document and skip again with a more specific reason.

## 8. Success metrics

- **Adoption:** N/A (internal cleanup, not user-facing).
- **Engagement:** N/A.
- **Quality (the only KPIs that matter):**
  - `:backend:test` baseline: 25 failures → 0 failures by end of wave.
  - Skipped-test count: 10 → ≤ 4 (Wave 23's 4 disabled cases or fewer if Phase 5 unblocks them).
  - PROD Sentry: zero `duplicate key value violates unique constraint "job_posting_slug_key"` exceptions in the 14 days post-deploy (baseline: in Wave 23 audit window we saw at least 2 instances, all from im-qa's seed runs).
