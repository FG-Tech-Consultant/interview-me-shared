# Plan 021 — Tech Debt Cleanup (Wave 29)

**Spec:** [spec.md](./spec.md)
**Wave target:** 29
**Owner:** im-dev (implementation), im-qa (verification), im-pm (review)

## 1. Approach

Two parallel tracks; both must land in the same merge commit so CI goes green in one step.

### Track A — slug constraint
One Liquibase migration with three changesets, deployed via the standard `bash buildImage.sh` + `docker compose up -d` flow. No application code change. Verification is a small integration test pair (AC-6 + AC-7) added to `JobPostingServiceIntegrationTest` (new file extending `AbstractIntegrationTest`).

### Track B — backend tests
Five categories, each tackled in its own commit (or one fat commit with categorized sections — implementer's choice; reviewers prefer split):
1. **initializationError → `AbstractIntegrationTest`** (7 classes)
2. **Mockito strict-stubbing** — remove unused stubs (`LinkedInAnalysisServiceTest`, `UserSkillServiceTest`)
3. **Mock NPE / verification mismatches** (`PublicProfileServiceTest`, `SkillServiceTest`)
4. **`CoinWalletIntegrationTest` balance assertions** — diagnose tenant context / wallet-state bleed
5. **(Optional) re-enable `ChatServiceTest` × 3** — only if mechanical

## 2. Modules touched

- `src/sboot/src/main/resources/db/changelog/YYYYMMDDHHMMSS-job-posting-slug-partial-unique.xml` — new
- `src/sboot/src/main/resources/db/changelog/db.changelog-master.yaml` — append include
- `src/backend/src/test/java/com/interviewme/billing/service/CoinWalletServiceTest.java` — refactor to extend `AbstractIntegrationTest`
- `src/backend/src/test/java/com/interviewme/billing/service/FreeTierServiceTest.java` — same
- `src/backend/src/test/java/com/interviewme/controller/AuthControllerTest.java` — same
- `src/backend/src/test/java/com/interviewme/profile/controller/ProfileControllerTest.java` — same
- `src/backend/src/test/java/com/interviewme/repository/ProfileRepositoryTenantIsolationTest.java` — same (note: was `@DataJpaTest`; convert to `AbstractIntegrationTest` or change to `@SpringBootTest(classes = AbstractIntegrationTest.TestApplication.class)` if `@DataJpaTest`'s sliced context is required for behavior)
- `src/backend/src/test/java/com/interviewme/service/EducationServiceTest.java` — same
- `src/backend/src/test/java/com/interviewme/service/ProfileServiceTest.java` — same
- `src/backend/src/test/java/com/interviewme/service/JobExperienceServiceTest.java` — un-`@Disabled` + apply pattern
- `src/backend/src/test/java/com/interviewme/integration/CoinWalletIntegrationTest.java` — fix `setUp` / state bleed
- `src/backend/src/test/java/com/interviewme/service/LinkedInAnalysisServiceTest.java` — remove unused stubs
- `src/backend/src/test/java/com/interviewme/service/PublicProfileServiceTest.java` — re-align mocks
- `src/backend/src/test/java/com/interviewme/service/SkillServiceTest.java` — add missing `@Mock` deps
- `src/backend/src/test/java/com/interviewme/service/UserSkillServiceTest.java` — remove 1 stub
- `src/backend/src/test/java/com/interviewme/service/ChatServiceTest.java` — (optional) un-`@Disabled` × 3
- `src/backend/src/test/java/com/interviewme/integration/JobPostingServiceIntegrationTest.java` — new (Track A verification)
- `src/gradle.properties` — `appVersion=X.Y.Z+1` (PATCH bump)
- `src/frontend/package.json` — `"version": "X.Y.Z+1"` (must match)

**No production source under `src/backend/src/main/java/` is modified** (AC-8). Verified via `git diff main -- src/backend/src/main/java/` returning empty before commit.

## 3. API contracts

N/A — no endpoint shape change. The slug fix is an internal data-integrity correction that the API contract already documented (slug is reusable after delete; the bug was the constraint, not the contract).

## 4. Liquibase migration — concrete shape

File: `src/sboot/src/main/resources/db/changelog/YYYYMMDDHHMMSS-job-posting-slug-partial-unique.xml`

```xml
<?xml version="1.0" encoding="UTF-8"?>
<databaseChangeLog
    xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog
    http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-4.20.xsd">

    <!--
        Wave 29 / Spec 021 — partial unique on job_posting.slug.
        The original migration (20260429213000) ships slug with
        constraints unique="true" — Liquibase emits this as a global
        unique constraint named job_posting_slug_key. Soft-deleted rows
        keep their slug "occupied", which breaks JobPostingService's
        existsBySlugAndDeletedAtIsNull(...) loop and surfaces as 500
        when a recruiter recreates a same-titled job.
        This migration drops the global constraint + redundant non-unique
        index, then creates a partial unique index that scopes uniqueness
        to live (deleted_at IS NULL) rows. CONCURRENTLY chosen so PROD's
        rebuild does not lock the table for writes.
    -->

    <changeSet id="20260507120000-1" author="im-dev" runInTransaction="false">
        <sql>ALTER TABLE job_posting DROP CONSTRAINT IF EXISTS job_posting_slug_key</sql>
        <sql>DROP INDEX IF EXISTS job_posting_slug_key</sql>
        <rollback>
            <sql>
                ALTER TABLE job_posting
                ADD CONSTRAINT job_posting_slug_key UNIQUE (slug)
            </sql>
        </rollback>
    </changeSet>

    <changeSet id="20260507120000-2" author="im-dev" runInTransaction="false">
        <sql>DROP INDEX IF EXISTS idx_job_posting_slug</sql>
        <rollback>
            <sql>CREATE INDEX idx_job_posting_slug ON job_posting (slug)</sql>
        </rollback>
    </changeSet>

    <changeSet id="20260507120000-3" author="im-dev" runInTransaction="false">
        <sql>
            CREATE UNIQUE INDEX CONCURRENTLY uq_job_posting_slug_active
            ON job_posting (slug)
            WHERE deleted_at IS NULL
        </sql>
        <rollback>
            <sql>DROP INDEX CONCURRENTLY IF EXISTS uq_job_posting_slug_active</sql>
        </rollback>
    </changeSet>

</databaseChangeLog>
```

Master changelog append:

```yaml
  - include:
      file: db/changelog/YYYYMMDDHHMMSS-job-posting-slug-partial-unique.xml
```

(timestamp: replace placeholder with `date +"%Y%m%d%H%M%S"` at implementation time; must sort *after* `20260506034244-add-user-google-subject-id.xml` per Wave 26 in-flight)

**CONCURRENTLY caveats documented inline in the changeset comment:** if a concurrent INSERT violates the predicate during the build the index becomes `INVALID`; recovery is `DROP INDEX CONCURRENTLY` + retry. Document this in commit body too.

## 5. Test strategy

### Pre-flight
1. `cd src && ./gradlew :backend:test --console=plain 2>&1 | tee /tmp/baseline.txt` — capture failure count + identities (already done in this spec; baseline is 411 / 25 failed / 10 skipped).
2. Note total wall-clock for AC-10 comparison.

### Per-category verification
- After Phase 2: rerun `:backend:test`, expect initializationError count to drop to 0.
- After Phase 3: rerun, expect Mockito strict-stubbing failures to drop to 0.
- After Phase 4: rerun, expect NPE / WantedButNotInvoked failures to drop to 0; CoinWalletIntegration to be green.
- After Phase 5 (if executed): expect skipped count to fall by up to 4.

### Final gate
- `:backend:test` exits 0, 0 failures, ≤ 4 skipped.
- `OAuth2KeyRotationIntegrationTest` 6/6 (AC-2).
- `ByokEncryptionIntegrationTest` 9/9 (AC-3).
- `JobPostingServiceIntegrationTest` (new): two cases — soft-delete-then-recreate succeeds; two-active-same-slug fails. Both green.
- E2E smoke: `cd ../e2e && npm run test:smoke` — fully green.

### DB verification
After DEV deploy:
```bash
docker exec -it interview-me-dev-postgres psql -U interviewme -d interviewme \
  -c '\d+ job_posting' | grep -E 'slug|uq_'
```
Expect to see exactly:
- `uq_job_posting_slug_active` UNIQUE, btree, partial WHERE (deleted_at IS NULL)
- No `job_posting_slug_key`
- No `idx_job_posting_slug`

## 6. Rollout

### DEV (first)
1. Bump version (`gradle.properties` + `frontend/package.json`).
2. `cd src && bash buildImage.sh <new-version>` — build JAR + Docker image.
3. `cd src/others/docker && docker compose up -d` — deploy to DEV.
4. Verify migration applied: `docker logs interview-me-dev-app | grep -i liquibase | tail -20` — expect `ChangeSet 20260507120000-{1,2,3} ran successfully`.
5. Verify schema: `\d+ job_posting` (above).
6. Run smoke E2E: `cd ../e2e && TEST_ENV=dev npm run test:smoke`.
7. Manual sanity: post a job in DEV, soft-delete it, post again with same title — confirm 200, not 500.

### PROD (second; only after Fernando approves)
1. `cd src && IM_APP_VERSION=<new-version> docker compose up -d`.
2. Tail logs: watch for `CREATE INDEX CONCURRENTLY` to complete (may take 30-90s on a populated table).
3. Verify with same `\d+ job_posting`.
4. Smoke against PROD: `cd ../e2e && TEST_ENV=prod npm run test:smoke`.
5. Watch Sentry for 1h — no `duplicate key` exceptions.

### Rollback procedure
- If migration fails mid-flight (`INVALID` index): `DROP INDEX CONCURRENTLY IF EXISTS uq_job_posting_slug_active`, recreate the global constraint via the rollback in changeset 1, mark Liquibase changeset as failed via `databasechangelog` row update, redeploy previous image.
- If a test "fix" introduces a regression caught in DEV smoke: `git revert` the offending commit, rebuild, redeploy DEV. The slug migration is independent so it can stay applied.

## 7. Dependencies

- **Wave 22** (`AbstractIntegrationTest` + `TestApplication`) — landed `e7149db`. Pattern is the basis for Phase 2.
- **Wave 23** (`@Disabled` reasons documented) — provides exact failure descriptions for re-enable decisions.
- **Wave 26 (in flight, Google OAuth)** — its own spec dir is `specs/02X-google-oauth-...`; do NOT touch. The new migration's timestamp must sort after Wave 26's `20260506034244-add-user-google-subject-id.xml`.
- **None on the test-fix track** — purely test-side.

## 8. Effort estimate

| Phase | Complexity | Wall-clock |
|-------|-----------|-----------|
| 0 — inventory | S | 15 min (already done by spec writer) |
| 1 — slug migration + integration test | S | 45 min |
| 2 — initializationError × 7 | M | 90 min |
| 3 — Mockito strictness × 2 files | S | 30 min |
| 4 — NPE / mock × 4 files | M | 90 min |
| 5 — re-enable @Disabled × 4 (optional) | S | 45 min |
| 6 — verify + DEV deploy + smoke + commit | S | 30 min |
| **Total** | | **~5 hours** |

PROD deploy and smoke add ~30 min once approved.
