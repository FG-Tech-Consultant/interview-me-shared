# Golden Examples — copy these patterns

> **Best used when:** you are writing a new controller, service, repository, entity, migration, React page, API client, or test and want the canonical shape.
> **Read before editing:** the target file — then open the matching example and follow it.
> **Related docs:** [`README.md`](./README.md) · [`verified-commands.md`](./verified-commands.md) · rules live in root & `src/` [`AGENTS.md`](../../AGENTS.md)
> **Last verified:** 2026-07-07 — every path below was confirmed to exist.

**Show, don't tell.** Instead of re-describing patterns, follow the real file. The rules these files embody are stated once in `src/AGENTS.md` (tenant gate, `@Transactional` boundary, soft-auth probe, subpath). Don't re-derive — mirror the exemplar.

## Module layout (non-obvious — read this first)

The backend is split across **two** Gradle modules:
- `src/backend/` — plain library: **entities, controllers, services, repositories, DTOs** live here.
- `src/sboot/` — Spring Boot bootstrap: `Application`, config, `application*.yml`, and **all Liquibase migrations** (`src/sboot/src/main/resources/db/changelog/`).

So: a new endpoint is code in `src/backend`; its migration is in `src/sboot`. Agents that grep only `src/backend` for migrations find nothing — that's expected.

## Backend (Java / Spring Boot 3.4.2)

| Task | Follow this file | What it demonstrates |
|---|---|---|
| New REST controller | `src/backend/src/main/java/com/interviewme/controller/HiringManagerController.java` | Class-level `@PreAuthorize("hasRole('COMPANY_ADMIN')")` + the documented 2-layer tenant gate; readOnly-on-GET / no-tx-on-writes convention. Alt: `.../controller/JobPostingController.java` |
| New service | `src/backend/src/main/java/com/interviewme/service/JobExperienceService.java` | `@Transactional(readOnly=true)` on reads; `TenantContext.getCurrentTenantId()` + `findByIdAndTenantId` ownership check before returning |
| New repository | `src/backend/src/main/java/com/interviewme/repository/JobPostingRepository.java` | Tenant-scoped derived finders, `@Query` JPQL join, `@Modifying` update, and the documented `*AcrossTenants` native-query cross-tenant exception |
| New entity | `src/backend/src/main/java/com/interviewme/model/Company.java` | `@Entity` + `@Filter(name="tenantFilter", condition="tenant_id = :tenantId")` + non-null `tenant_id`. Alt: `.../model/JobApplication.java` |
| New DTO | `src/backend/src/main/java/com/interviewme/dto/skill/SkillDto.java` (plain) · `.../dto/hiringmanager/HiringManagerCreateRequest.java` (validated request record with Jakarta annotations) | `record` DTOs; note DTOs live in both `com.interviewme.dto.*` and feature-local `...<feature>.dto.*` |
| New migration | `src/sboot/src/main/resources/db/changelog/20260706120000-add-certification-table.xml` | Idempotent pattern: `<preConditions onFail="MARK_RAN"><not><tableExists>`, `tenant_id` FK, `<rollback><dropTable>`. Register it in `.../db.changelog-master.yaml`. Full rules: `.specify/memory/liquibase-guidelines.md` |
| Unit test | `src/backend/src/test/java/com/interviewme/service/JobExperienceServiceTest.java` | Focused Mockito unit test |
| Integration test | `src/backend/src/test/java/com/interviewme/integration/TenantIsolationIntegrationTest.java` | Extends `AbstractIntegrationTest`; the canonical multi-tenant isolation test shape |

## Frontend (React 18 + TS + MUI + i18n)

| Task | Follow this file | What it demonstrates |
|---|---|---|
| New page | `src/frontend/src/pages/JobPostingFormPage.tsx` | MUI + `useTranslation` + react-query + typed API client + `data-testid` on every interactive element. Alt: `src/frontend/src/pages/PublicJobPage.tsx` |
| Call the API | `src/frontend/src/api/client.ts` | The shared `apiClient`: `axios.create({ baseURL: \`${import.meta.env.BASE_URL}api\` })`, JWT + `Accept-Language` interceptor, selective 401→login redirect. **Always import this — do not create ad-hoc axios instances** (except the soft-auth case below) |
| Public/auth-aware component | `src/frontend/src/components/public-profile/RecruiterContactCard.tsx` | The **soft-auth** pattern: a separate `softAuthClient` axios instance WITHOUT the 401-redirect, so expired-token visitors aren't bounced off a public page. Alt: `.../components/public-job/JobFitFromProfileBanner.tsx` |
| Add UI strings | edit BOTH `src/frontend/src/locales/en/<ns>.json` AND `src/frontend/src/locales/pt-BR/<ns>.json`, register the namespace in `src/frontend/src/i18n.ts` | i18n lockstep (en + pt-BR always together) |

## E2E (Playwright + POM)

| Task | Follow this file | What it demonstrates |
|---|---|---|
| New spec | `e2e/src/tests/hiring-manager.spec.ts` | Test drives the app only through Page Objects |
| New Page Object | `e2e/src/pages/JobPostingFormPage.ts` | <150 lines, readonly typed `Locator`s via `getByTestId`, relative-path `goto()`, action + assertion methods; re-exported from `e2e/src/pages/index.ts` |
