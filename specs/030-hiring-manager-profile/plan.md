# Implementation Plan: Hiring Manager Profile (Spec 030)

**Feature ID:** 030-hiring-manager-profile
**Wave target:** 33
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0

---

## Executive Summary

Wave 030 introduces the `HiringManager` entity and its admin-curated public profile at `/m/{tenant-slug}/{hm-slug}`, plus a nullable FK on `JobPosting` (`hiring_manager_id`) that lets every job link to one HM. The implementation reuses Interview Me's existing patterns for tenant-filtered entities (JPA `@Filter`), slug uniqueness via partial unique indexes, sanitized markdown rendering, and SEO-aware public pages with React Helmet + BrandedThemeProvider.

The plan is split into **backend** (entity, repository, service, controllers — admin + public — DTOs, validation, sanitization), **frontend** (admin CRUD pages, public profile page, job-page integration), and **database** (one Liquibase migration). E2E coverage lives in `e2e/`. The work is sized to land in a single ~2-day wave; no async jobs, no LLM calls, no new infra.

**Key Deliverables:**
- `HiringManager` JPA entity + repository + service + 2 controllers (admin private + public).
- `JobPosting.hiring_manager_id` nullable FK + service-layer linkage handling.
- Liquibase migration creating `hiring_manager` + altering `job_posting`, with `<rollback>`.
- Frontend: admin list/form pages at `/company/hiring-managers` (+ `/new`, `/:id/edit`); public page at `/m/:tenantSlug/:hmSlug`; HM card embed on `/jobs/:companySlug/:jobSlug`.
- i18n keys in `hiringManager.json` (en + pt-BR).
- E2E test: admin creates HM → links to job → anonymous candidate browses job → clicks HM → sees profile.

**Timeline:** 2 days (16 hours total — see tasks.md).
**Complexity:** Medium.

---

## Constitution Check

### Applicable Principles Validation

**✅ Principle 1: Simplicity First**
- **Alignment:** No new microservice, no new infra. Reuses existing JPA/tenant filter, markdown sanitizer, BrandedThemeProvider, slug-uniqueness patterns.
- **Evidence:** Single new entity; one migration; two controllers; no async pipeline.
- **Gate:** PASSED.

**✅ Principle 2: Containerization**
- **Alignment:** No new container or service.
- **Evidence:** Code lands in existing `backend` module + `frontend` module within the same monolithic Docker image.
- **Gate:** PASSED.

**✅ Principle 3: Modern Java Standards**
- **Alignment:** Java 25 records for DTOs; Spring Boot 4.x; Lombok for entity boilerplate (consistent with codebase).
- **Gate:** PASSED.

**✅ Principle 4: Data Sovereignty and Multi-Tenant Isolation**
- **Alignment:** `HiringManager` carries `tenant_id` with index + JPA `tenantFilter`. Slug unique per tenant. Public route resolves tenant from URL segment, never cross-tenant.
- **Evidence:** Partial unique index on `(tenant_id, slug) WHERE deleted_at IS NULL`. Service-layer cross-tenant check on HM-to-Job linkage.
- **Gate:** PASSED.

**✅ Principle 5: AI Integration**
- **Alignment:** N/A. No LLM use.
- **Gate:** N/A.

**✅ Principle 6: Observability and Debugging**
- **Alignment:** SLF4J structured logging on admin endpoints (create / update / delete) + on bio-sanitization rejection. New audit tag `feature=HIRING_MANAGER_CRUD` if Wave 28 audit captures admin endpoints (which it does — `/api/v1/**` is on the audited chain).
- **Gate:** PASSED.

**✅ Principle 7: Security and Credential Management**
- **Alignment:** Markdown sanitization (server + client). URL-scheme allowlist (https only). Slug regex `^[a-z0-9-]+$`. Privacy-by-default `accepts_direct_messages=false`. Public response strips internal fields.
- **Evidence:** `HiringManagerSanitizer` server-side; DOMPurify client-side; `@PreAuthorize("hasRole('COMPANY_ADMIN')")` on admin endpoints; `permitAll` on public endpoint with explicitly curated DTO.
- **Gate:** PASSED.

**✅ Principle 8: Multi-Tenant Architecture**
- **Alignment:** `tenant_id` column + JPA filter + same-tenant assertion on the HM-to-Job linkage.
- **Gate:** PASSED.

**✅ Principle 9: Freemium / Coin-Based Monetization**
- **Alignment:** N/A. HM profile is part of the free tier. No coin spend.
- **Gate:** N/A.

**✅ Principle 10: Full-Stack Modularity and Separation of Concerns**
- **Alignment:** `HiringManagerService` ≤ 250 lines. Admin and public controllers split. Frontend page components ≤ 300 lines (the public page + admin form may approach 250-280, kept under cap).
- **Gate:** PASSED.

**✅ Principle 11: Database Schema Evolution**
- **Alignment:** One Liquibase migration, timestamp-named, with `<rollback>` tags.
- **Evidence:** `YYYYMMDDHHMMSS-add-hiring-manager-and-job-fk.xml`.
- **Gate:** PASSED.

**✅ Principle 12: Async Job Processing**
- **Alignment:** N/A. No async jobs.
- **Gate:** N/A.

**✅ Principle 13: LinkedIn Compliance**
- **Alignment:** N/A. No LinkedIn API integration. Public-link URL fields accept LinkedIn URLs as opaque strings.
- **Gate:** N/A.

**✅ Principle 14: Event-Driven Architecture**
- **Alignment:** No domain events in v1. Wave 033 will introduce `DirectMessageRequestedEvent` when the stub button becomes real.
- **Gate:** N/A.

**i18n Amendment:** All UI strings in `hiringManager.json` namespace, en + pt-BR. Bio content NOT translated (UGC).

**Subpath rule:** All frontend internal URLs use `${import.meta.env.BASE_URL}` prefix.

**Transaction boundary rule:** `@Transactional(readOnly = true)` on read paths; `@Transactional` on writes. Both on controllers and services.

### Overall Constitution Compliance: ✅ PASSED

---

## Technical Architecture

### Component Diagram

```
┌─────────────────────────────────────────────────────────────┐
│              Browser (React SPA / SSR)                       │
│   /company/hiring-managers     → admin CRUD                  │
│   /jobs/:companySlug/:jobSlug → job page (renders HM card)   │
│   /m/:tenantSlug/:hmSlug      → public HM profile            │
└──────────────────────┬──────────────────────────────────────┘
                       │ REST
                       ▼
┌─────────────────────────────────────────────────────────────┐
│                Spring Boot (Java 25)                         │
│  ┌────────────────────────────────────────────────────────┐ │
│  │  HiringManagerController (admin, COMPANY_ADMIN)        │ │
│  │   POST   /api/v1/hiring-managers                       │ │
│  │   GET    /api/v1/hiring-managers                       │ │
│  │   GET    /api/v1/hiring-managers/{id}                  │ │
│  │   PUT    /api/v1/hiring-managers/{id}                  │ │
│  │   DELETE /api/v1/hiring-managers/{id}                  │ │
│  │  ────────────────────────────────────────────────────  │ │
│  │  PublicHiringManagerController (permitAll)             │ │
│  │   GET /api/public/hiring-managers/{tSlug}/{hmSlug}     │ │
│  │  ────────────────────────────────────────────────────  │ │
│  │  JobPostingController (existing — extended)            │ │
│  │   PUT /api/v1/jobs/{slug}  ← accepts hiring_manager_id │ │
│  └────────────────────┬───────────────────────────────────┘ │
│                       ▼                                      │
│  ┌────────────────────────────────────────────────────────┐ │
│  │  HiringManagerService (≤ 250 lines)                    │ │
│  │   - CRUD with tenant filter                            │ │
│  │   - slug-uniqueness check                              │ │
│  │   - bio markdown server-side sanitization              │ │
│  │   - URL scheme validation                              │ │
│  │   - soft delete + clearLinkedJobs                      │ │
│  │  ────────────────────────────────────────────────────  │ │
│  │  PublicHiringManagerService                            │ │
│  │   - tenantSlug → tenant_id resolution (via Company)    │ │
│  │   - public DTO assembly (no PII leak)                  │ │
│  │   - openJobs query                                     │ │
│  │  ────────────────────────────────────────────────────  │ │
│  │  JobPostingService (existing — extended)               │ │
│  │   - validates HM same-tenant on link                   │ │
│  │   - JobPostingDto carries hiringManager preview        │ │
│  └────────────────────┬───────────────────────────────────┘ │
│                       ▼                                      │
│  ┌────────────────────────────────────────────────────────┐ │
│  │  Spring Data JPA Repositories (tenant-filtered)        │ │
│  │   HiringManagerRepository                              │ │
│  │   JobPostingRepository (existing)                      │ │
│  │   CompanyRepository (existing)                         │ │
│  │  PostgreSQL 18 — hiring_manager + job_posting          │ │
│  └────────────────────────────────────────────────────────┘ │
└─────────────────────────────────────────────────────────────┘
```

### Request Flow: Public HM Page

```
1. Browser GET /interviewme-app/m/sigma-software-group/maria-santos
2. React Router resolves to <PublicHiringManagerPage tenantSlug=... hmSlug=...>
3. React Query fires GET /api/public/hiring-managers/sigma-software-group/maria-santos
4. PublicHiringManagerController → PublicHiringManagerService.getBySlugs(tSlug, hmSlug)
5. Service:
   a. companyRepository.findBySlug(tSlug)  → returns Company (carrying tenant_id)
   b. hiringManagerRepository.findByTenantIdAndSlugAndDeletedAtIsNull(company.tenantId, hmSlug)
   c. jobPostingRepository.findActiveByHiringManagerId(hm.id, tenant_id)
   d. assemble PublicHiringManagerDto (no tenant_id, no user_id, no internal fields)
6. Controller returns DTO; sanitized bio_md remains a markdown string (client renders).
7. React renders hero → bio (rendered via react-markdown + DOMPurify on output) → links → openJobs cards.
8. React Helmet writes <title>, OG meta tags into <head>.
9. BrandedThemeProvider applies company.brandColor.
```

---

## Technology Stack

### Core Framework
- **Spring Boot:** existing (4.x) — no new deps.
- **Java:** 25 (records for DTOs).
- **Build Tool:** Gradle (existing).

### New Dependencies
None. DOMPurify (frontend) and `commonmark-java` / `flexmark` (backend, if used elsewhere) are already project dependencies.

### Frontend Technologies

**New TypeScript modules:**
- `frontend/src/api/hiringManagerApi.ts` — admin CRUD client.
- `frontend/src/api/publicHiringManagerApi.ts` — public fetch.
- `frontend/src/types/hiringManager.ts` — `HiringManager`, `HiringManagerCreateRequest`, `HiringManagerUpdateRequest`, `PublicHiringManager` types.

**New React pages/components:**
- `frontend/src/pages/company/HiringManagersListPage.tsx` (admin list)
- `frontend/src/pages/company/HiringManagerFormPage.tsx` (admin create/edit, single page with mode prop)
- `frontend/src/pages/public/PublicHiringManagerPage.tsx` (public profile)
- `frontend/src/components/job/HiringManagerCard.tsx` (embed on PublicJobPage)

**Updated frontend files:**
- `frontend/src/App.tsx` — register new routes (`/company/hiring-managers`, `/m/:tenantSlug/:hmSlug`).
- `frontend/src/components/layout/Sidebar.tsx` — add admin sidebar entry under Company section.
- `frontend/src/pages/company/JobPostingFormPage.tsx` — add HM autocomplete.
- `frontend/src/pages/public/PublicJobPage.tsx` — embed `<HiringManagerCard>`.
- `frontend/src/types/jobPosting.ts` — add `hiringManagerId` (request) + `hiringManager` preview (response).

**i18n:**
- `frontend/src/locales/en/hiringManager.json`
- `frontend/src/locales/pt-BR/hiringManager.json`

### External Services/Tools
- None.

---

## Service Decomposition

### Backend Services (Java)

**Business Logic Services:**

- `HiringManagerService` (target ≤ 240 lines)
  - **Responsibility:** CRUD lifecycle for `HiringManager` within current tenant.
  - **Methods:** `create(req)`, `findAll()`, `findById(id)`, `update(id, req)`, `delete(id)` (soft), `clearJobsLinkedTo(hmId)` (called from delete; bulk-update `JobPosting.hiring_manager_id = null` for linked jobs in same tenant).
  - **Dependencies:** `HiringManagerRepository`, `JobPostingRepository`, `HiringManagerSanitizer`, `TenantContext`.
  - **Transactions:** `@Transactional` on writes, `@Transactional(readOnly = true)` on reads.

- `PublicHiringManagerService` (target ≤ 120 lines)
  - **Responsibility:** Public read-only assembly of HM DTO, including company preview + open jobs.
  - **Methods:** `getBySlugs(tenantSlug, hmSlug)` — returns `PublicHiringManagerDto` or throws `NotFoundException`.
  - **Dependencies:** `CompanyRepository`, `HiringManagerRepository`, `JobPostingRepository`.
  - **Transactions:** `@Transactional(readOnly = true)`.

- `HiringManagerSanitizer` (target ≤ 80 lines)
  - **Responsibility:** Server-side validation/sanitization of bio markdown + URL fields.
  - **Methods:** `sanitizeBio(md)` (rejects raw HTML / `<script>` / `javascript:` URLs, returns clean markdown string), `validateUrlScheme(url)` (returns boolean for https-only).

- `JobPostingService` (existing — minor extension)
  - **Added:** `linkHiringManager(jobId, hmId)` validates same-tenant + persists FK. `unlinkHiringManager(jobId)` clears FK. `JobPostingMapper` extended to populate `hiringManager` preview on response.

**Controllers:**

- `HiringManagerController` (target ≤ 150 lines)
  - **Endpoints:** POST/GET-list/GET-by-id/PUT/DELETE under `/api/v1/hiring-managers`.
  - `@PreAuthorize("hasRole('COMPANY_ADMIN')")` on all methods.
  - `@Transactional(readOnly=true)` on GETs; `@Transactional` on writes.

- `PublicHiringManagerController` (target ≤ 80 lines)
  - **Endpoints:** GET `/api/public/hiring-managers/{tenantSlug}/{hmSlug}`.
  - permitAll (configured in `SecurityConfig` as part of the `/api/public/**` permitAll list — already exists).
  - `@Transactional(readOnly=true)`.

### Frontend Modules (TypeScript)

- `hiringManagerApi.ts` (~80 lines): `createHM()`, `listHMs()`, `getHM(id)`, `updateHM(id, req)`, `deleteHM(id)`.
- `publicHiringManagerApi.ts` (~30 lines): `getPublicHM(tenantSlug, hmSlug)`.
- `HiringManagersListPage.tsx` (~150 lines): table view + Add CTA + Edit/Delete.
- `HiringManagerFormPage.tsx` (~280 lines): form fields, slug auto-gen, MD preview, tag autocomplete, link inputs, opt-in toggle, save handler.
- `PublicHiringManagerPage.tsx` (~250 lines): hero, bio, links, open-jobs list, SEO meta tags, brand-color theme wrapping, opt-in stub.
- `HiringManagerCard.tsx` (~80 lines): avatar + name + role + read-more link, embeds in PublicJobPage.

---

## Implementation Phases

### Phase 1: Database + Backend Domain (4h)

**Tasks:**
1. Liquibase migration: `hiring_manager` table + `job_posting.hiring_manager_id` ALTER + indexes + FKs.
2. JPA entity `HiringManager.java` (consistent with `Company.java` style — `@Filter("tenantFilter")`, `@PrePersist`/`@PreUpdate`, jsonb columns via Hypersistence `JsonBinaryType`).
3. Extend `JobPosting.java` with `hiringManagerId` field.
4. `HiringManagerRepository` + custom queries (`findByTenantIdAndSlugAndDeletedAtIsNull`, `findActiveByHiringManagerId`).

**Deliverables:**
- Migration applies cleanly on DEV `:sboot:bootRun`.
- Entities compile.

**Validation:**
- [ ] `./gradlew :sboot:bootJar -x test` succeeds.
- [ ] DEV DB shows `hiring_manager` + `job_posting.hiring_manager_id` column.
- [ ] Rollback test on a clean DB returns schema to pre-migration.

---

### Phase 2: Backend Service + Controllers + Validation (4h)

**Tasks:**
1. `HiringManagerSanitizer` — bio markdown + URL validation.
2. `HiringManagerService` CRUD + soft delete + clearJobsLinkedTo.
3. `PublicHiringManagerService` — tenant-slug resolution + public DTO assembly.
4. `HiringManagerController` (admin) + `PublicHiringManagerController`.
5. DTOs: `HiringManagerCreateRequest`, `HiringManagerUpdateRequest`, `HiringManagerResponse`, `PublicHiringManagerResponse`, `HiringManagerPreview`.
6. Extend `JobPostingDto` + `JobPostingMapper` to carry `hiringManager` preview.
7. Update SecurityConfig `/api/public/hiring-managers/**` permitAll (verify already in scope of `/api/public/**` wildcard).

**Deliverables:**
- All endpoints respond per FRs.
- Bio XSS payloads rejected at server.

**Validation:**
- [ ] Manual curl tests for admin POST + public GET succeed.
- [ ] `<script>` payload in bio returns 400 with helpful error code.
- [ ] Cross-tenant fetch returns 404.

---

### Phase 3: Frontend Admin (3h)

**Tasks:**
1. `hiringManagerApi.ts` client.
2. `HiringManagersListPage.tsx` + sidebar entry.
3. `HiringManagerFormPage.tsx` (create + edit modes).
4. Slug auto-generation hook (reused from existing slug pattern in `JobPostingFormPage`).
5. Markdown preview (reuse pattern from existing JobPosting description editor).
6. Tag autocomplete (reuse existing skill-tag input).
7. Public link inputs (5 fields).
8. `accepts_direct_messages` toggle with helper text.
9. i18n keys (en + pt-BR).
10. Job posting form: HM autocomplete dropdown.

**Deliverables:**
- Admin can fully CRUD HMs in DEV browser.

**Validation:**
- [ ] Manual UAT: create → edit → list → delete cycle works.
- [ ] Slug collision shows inline error.
- [ ] Form validation matches server validation (parity).

---

### Phase 4: Frontend Public + SEO + Branding (3h)

**Tasks:**
1. `publicHiringManagerApi.ts` client.
2. `PublicHiringManagerPage.tsx` with hero, bio (rendered via `react-markdown` then DOMPurify-sanitized output), links, open-jobs, opt-in stub.
3. React Helmet meta tags (`<title>`, `og:*`, `twitter:card`).
4. `BrandedThemeProvider` wrap (Wave 30.3 dependency — fallback to MUI primary if missing).
5. `HiringManagerCard.tsx` embed on `PublicJobPage.tsx`.
6. Empty-state handling (no photo / no bio / no links / no jobs).
7. Subpath-aware internal links (`${import.meta.env.BASE_URL}m/...`).
8. App.tsx route registration.

**Deliverables:**
- Public page renders correctly with SEO metadata in `<head>`.

**Validation:**
- [ ] Curl `/m/sigma-software-group/maria-santos` returns proper meta tags.
- [ ] Twitter Card Validator passes.
- [ ] Brand color applied (when company has one).
- [ ] Opt-in stub button hidden when flag false.

---

### Phase 5: E2E + Polish (2h)

**Tasks:**
1. E2E spec: `e2e/src/tests/hiring-manager/hiring-manager-flow.spec.ts`.
2. POM: `e2e/src/pages/HiringManagerAdminPage.ts`, `HiringManagerPublicPage.ts`.
3. Test data: extend `e2e/src/fixtures/test-data.ts` with HM seed.
4. Cross-tenant 404 test.
5. Opt-in stub click → modal/toast assertion.
6. Subpath URL assertions (`toHaveURL(/\/interviewme-app\/m\/.../)`).
7. Final i18n review (no string literals in JSX).

**Deliverables:**
- Green E2E run on DEV.

**Validation:**
- [ ] `npx playwright test hiring-manager` passes locally.
- [ ] All scenarios in spec.md §3 covered.

---

## Data Model Implementation

### Database Schema

```sql
-- hiring_manager — admin-curated profile, tenant-scoped, soft-deletable
CREATE TABLE hiring_manager (
    id                       BIGSERIAL PRIMARY KEY,
    tenant_id                BIGINT NOT NULL,
    company_id               BIGINT NOT NULL REFERENCES company(id) ON DELETE CASCADE,
    user_id                  BIGINT REFERENCES users(id) ON DELETE SET NULL,
    name                     VARCHAR(150) NOT NULL,
    slug                     VARCHAR(100) NOT NULL,
    photo_url                VARCHAR(500),
    bio_md                   TEXT,
    role                     VARCHAR(150),
    years_in_company         SMALLINT,
    tech_stack               JSONB,
    links                    JSONB,
    accepts_direct_messages  BOOLEAN NOT NULL DEFAULT FALSE,
    created_at               TIMESTAMPTZ NOT NULL,
    updated_at               TIMESTAMPTZ NOT NULL,
    deleted_at               TIMESTAMPTZ
);

-- Partial unique: slug unique per tenant for active rows
CREATE UNIQUE INDEX uq_hiring_manager_tenant_slug_active
  ON hiring_manager (tenant_id, slug)
  WHERE deleted_at IS NULL;

CREATE INDEX idx_hiring_manager_company   ON hiring_manager (company_id);
CREATE INDEX idx_hiring_manager_tenant    ON hiring_manager (tenant_id);
CREATE INDEX idx_hiring_manager_user      ON hiring_manager (user_id) WHERE user_id IS NOT NULL;

-- job_posting extension
ALTER TABLE job_posting
  ADD COLUMN hiring_manager_id BIGINT
  REFERENCES hiring_manager(id) ON DELETE SET NULL;

CREATE INDEX idx_job_posting_hm ON job_posting (hiring_manager_id) WHERE hiring_manager_id IS NOT NULL;
```

### Liquibase Migration (declarative XML)

```xml
<?xml version="1.0" encoding="UTF-8"?>
<databaseChangeLog
    xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
    xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog
    http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-4.20.xsd">

  <changeSet id="YYYYMMDDHHMMSS-hiring-manager-1" author="wave-33">
    <createTable tableName="hiring_manager">
      <column name="id" type="BIGSERIAL" autoIncrement="true">
        <constraints primaryKey="true" nullable="false"/>
      </column>
      <column name="tenant_id" type="BIGINT"><constraints nullable="false"/></column>
      <column name="company_id" type="BIGINT"><constraints nullable="false"/></column>
      <column name="user_id" type="BIGINT"/>
      <column name="name" type="VARCHAR(150)"><constraints nullable="false"/></column>
      <column name="slug" type="VARCHAR(100)"><constraints nullable="false"/></column>
      <column name="photo_url" type="VARCHAR(500)"/>
      <column name="bio_md" type="TEXT"/>
      <column name="role" type="VARCHAR(150)"/>
      <column name="years_in_company" type="SMALLINT"/>
      <column name="tech_stack" type="jsonb"/>
      <column name="links" type="jsonb"/>
      <column name="accepts_direct_messages" type="BOOLEAN" defaultValueBoolean="false">
        <constraints nullable="false"/>
      </column>
      <column name="created_at" type="TIMESTAMPTZ"><constraints nullable="false"/></column>
      <column name="updated_at" type="TIMESTAMPTZ"><constraints nullable="false"/></column>
      <column name="deleted_at" type="TIMESTAMPTZ"/>
    </createTable>

    <addForeignKeyConstraint
      baseTableName="hiring_manager" baseColumnNames="company_id"
      referencedTableName="company" referencedColumnNames="id"
      onDelete="CASCADE"
      constraintName="fk_hiring_manager_company"/>

    <addForeignKeyConstraint
      baseTableName="hiring_manager" baseColumnNames="user_id"
      referencedTableName="users" referencedColumnNames="id"
      onDelete="SET NULL"
      constraintName="fk_hiring_manager_user"/>

    <sql>
      CREATE UNIQUE INDEX uq_hiring_manager_tenant_slug_active
        ON hiring_manager (tenant_id, slug)
        WHERE deleted_at IS NULL;
    </sql>
    <createIndex tableName="hiring_manager" indexName="idx_hiring_manager_company">
      <column name="company_id"/>
    </createIndex>
    <createIndex tableName="hiring_manager" indexName="idx_hiring_manager_tenant">
      <column name="tenant_id"/>
    </createIndex>

    <rollback>
      <sql>DROP INDEX IF EXISTS uq_hiring_manager_tenant_slug_active;</sql>
      <dropTable tableName="hiring_manager"/>
    </rollback>
  </changeSet>

  <changeSet id="YYYYMMDDHHMMSS-hiring-manager-2" author="wave-33">
    <addColumn tableName="job_posting">
      <column name="hiring_manager_id" type="BIGINT"/>
    </addColumn>

    <addForeignKeyConstraint
      baseTableName="job_posting" baseColumnNames="hiring_manager_id"
      referencedTableName="hiring_manager" referencedColumnNames="id"
      onDelete="SET NULL"
      constraintName="fk_job_posting_hiring_manager"/>

    <createIndex tableName="job_posting" indexName="idx_job_posting_hm">
      <column name="hiring_manager_id"/>
    </createIndex>

    <rollback>
      <dropForeignKeyConstraint baseTableName="job_posting" constraintName="fk_job_posting_hiring_manager"/>
      <dropColumn tableName="job_posting" columnName="hiring_manager_id"/>
    </rollback>
  </changeSet>

</databaseChangeLog>
```

(Timestamp generated at impl time.)

### Java Entities (sketch)

```java
@Entity
@Table(name = "hiring_manager")
@Data @NoArgsConstructor @AllArgsConstructor
@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")
public class HiringManager {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private Long tenantId;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "user_id")
    private Long userId;          // nullable; future claim flow

    @Column(nullable = false, length = 150)
    private String name;

    @Column(nullable = false, length = 100)
    private String slug;

    @Column(name = "photo_url", length = 500)
    private String photoUrl;

    @Column(name = "bio_md", columnDefinition = "TEXT")
    private String bioMd;

    @Column(length = 150)
    private String role;

    @Column(name = "years_in_company")
    private Short yearsInCompany;

    @Type(JsonBinaryType.class)
    @Column(name = "tech_stack", columnDefinition = "jsonb")
    private List<String> techStack;

    @Type(JsonBinaryType.class)
    @Column(columnDefinition = "jsonb")
    private Map<String, String> links;        // {linkedin, github, twitter, mastodon, website}

    @Column(name = "accepts_direct_messages", nullable = false)
    private Boolean acceptsDirectMessages = false;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Column(name = "deleted_at")
    private OffsetDateTime deletedAt;

    @PrePersist
    protected void onCreate() { createdAt = updatedAt = OffsetDateTime.now(); }

    @PreUpdate
    protected void onUpdate() { updatedAt = OffsetDateTime.now(); }
}
```

### DTOs (Java records)

```java
public record HiringManagerCreateRequest(
    @NotBlank @Size(max=150) String name,
    @NotBlank @Pattern(regexp="^[a-z0-9-]+$") @Size(max=100) String slug,
    @Pattern(regexp="^https://.*", message="photo URL must be https") @Size(max=500) String photoUrl,
    @Size(max=5000) String bioMd,
    @Size(max=150) String role,
    @Min(0) @Max(60) Integer yearsInCompany,
    @Size(max=20) List<@Size(max=32) String> techStack,
    Map<@Pattern(regexp="^(linkedin|github|twitter|mastodon|website)$") String,
        @Pattern(regexp="^https://.*") @Size(max=500) String> links,
    Boolean acceptsDirectMessages,
    @NotNull Long companyId
) {}

public record HiringManagerResponse(Long id, String name, String slug, String photoUrl,
    String bioMd, String role, Integer yearsInCompany, List<String> techStack,
    Map<String,String> links, Boolean acceptsDirectMessages, Long companyId,
    OffsetDateTime createdAt, OffsetDateTime updatedAt) {}

public record PublicHiringManagerResponse(String name, String slug, String photoUrl,
    String bioMd, String role, Integer yearsInCompany, List<String> techStack,
    Map<String,String> links, Boolean acceptsDirectMessages,
    CompanyPreview company, List<OpenJobPreview> openJobs) {

  public record CompanyPreview(String slug, String name, String logoUrl, String brandColor) {}
  public record OpenJobPreview(String slug, String companySlug, String title,
                               String location, String workModel) {}
}

public record HiringManagerPreview(String slug, String name, String photoUrl, String role) {}
```

---

## API Implementation

### New Endpoints

| Method | Path | Description | Auth | Request Body | Response |
|--------|------|-------------|------|--------------|----------|
| POST   | `/api/v1/hiring-managers` | Create HM | COMPANY_ADMIN | `HiringManagerCreateRequest` | `HiringManagerResponse` (201) |
| GET    | `/api/v1/hiring-managers` | List HMs in tenant | COMPANY_ADMIN | — | `List<HiringManagerResponse>` |
| GET    | `/api/v1/hiring-managers/{id}` | Get one (admin view) | COMPANY_ADMIN | — | `HiringManagerResponse` |
| PUT    | `/api/v1/hiring-managers/{id}` | Update HM | COMPANY_ADMIN | `HiringManagerUpdateRequest` | `HiringManagerResponse` |
| DELETE | `/api/v1/hiring-managers/{id}` | Soft delete + clear job links | COMPANY_ADMIN | — | 204 |
| GET    | `/api/public/hiring-managers/{tenantSlug}/{hmSlug}` | Public profile | None | — | `PublicHiringManagerResponse` |

### Updated Endpoints

| Method | Path | Change |
|--------|------|--------|
| PUT | `/api/v1/jobs/{slug}` | Accepts new optional `hiringManagerId` field |
| GET | `/api/public/jobs/{slug}` | Response carries `hiringManager: HiringManagerPreview \| null` |

---

## Security Implementation

### Authentication/Authorization Changes

- `HiringManagerController`: `@PreAuthorize("hasRole('COMPANY_ADMIN')")` at class level + per-method tenant-context check (handled by JPA `tenantFilter`).
- `PublicHiringManagerController`: permitAll (already covered by `/api/public/**` rule in `SecurityConfig`).
- No new SecurityFilterChain required.

### Data Protection Measures

- **Markdown sanitization (server):** `HiringManagerSanitizer.sanitizeBio()` rejects raw `<script>`, `<iframe>`, `<style>`, `<object>`, `<embed>`, `on*=` attribute patterns, and `javascript:` / `data:` URL schemes inside markdown links/images. Reject = 400 + error code `BIO_HTML_NOT_ALLOWED`.
- **Markdown rendering (client):** use `react-markdown` with a strict allow-list (headings, p, a (https only), strong, em, ul, ol, li, code, pre, blockquote, br) AND pipe its rendered HTML through DOMPurify before injecting into the DOM. No raw HTML pass-through anywhere in the rendering pipeline.
- **URL scheme allowlist:** all `*_url` and `links.*` fields validated server-side via `@Pattern("^https://.*")`.
- **Logging redaction:** no PII logged. Admin endpoints log entity ID + tenant ID only.

### Security Testing
- [ ] Bio with `<script>alert(1)</script>` returns 400.
- [ ] Bio with `[click](javascript:alert(1))` returns 400.
- [ ] Photo URL `http://...` returns 400.
- [ ] Cross-tenant slug fetch returns 404 (not 403, no enumeration leak).
- [ ] permitAll public endpoint does not leak `tenant_id`, `user_id`, internal timestamps.

---

## Performance Targets

| Metric | Target | Measurement |
|--------|--------|-------------|
| Public HM page load (cold) | p95 < 1.5s SSR or 2.5s CSR | Lighthouse + browser dev tools |
| Public HM endpoint | p95 < 200ms | Actuator metric |
| Admin list endpoint | p95 < 300ms (≤ 100 HMs) | Actuator metric |
| Admin form save | p95 < 500ms | Frontend timing API |

---

## Testing Strategy

### Test Pyramid

```
            E2E (1 main flow + 2 edge)
            /                        \
       Integration (controller layer)
        /                              \
   Unit (service, sanitizer, validator)
```

### Test Coverage Breakdown

**Unit:**
- `HiringManagerSanitizer`: bio HTML rejection, URL scheme rejection (10+ cases).
- `HiringManagerService`: slug-collision detection, soft delete + jobs cleanup, tenant filter.
- `PublicHiringManagerService`: tenant-slug resolution, cross-tenant 404, open-jobs filter.

**Integration:**
- `HiringManagerController`: full CRUD with `@SpringBootTest` + `MockMvc`. Auth + tenant + validation.
- `PublicHiringManagerController`: 200 with seeded HM; 404 for cross-tenant; 404 for soft-deleted.
- `JobPostingController`: linkage update + cross-tenant rejection.

**E2E (Playwright):**
- `hiring-manager-flow.spec.ts`:
  1. Admin login → create HM → fill form → save → verify in list.
  2. Admin link HM to existing job → save → verify on public job page.
  3. Anonymous browse public job page → click HM card → land on HM page → verify hero + bio + open-jobs.
  4. Admin set `accepts_direct_messages=true` → verify public CTA renders + click shows stub modal.
  5. Cross-tenant 404 (use two seeded tenants).

**Target Coverage:** 80% lines on new backend code.

---

## Deployment Strategy

### Local Development

```bash
cd src
./gradlew :sboot:bootRun     # auto-runs migration
# in another shell
cd src/frontend && npm run dev
```

### Docker Deployment

Standard workflow per workspace CLAUDE.md:
```bash
# bump src/gradle.properties + src/frontend/package.json (PATCH or MINOR)
cd src && bash buildImage.sh
cd src/others/docker && docker compose up -d   # DEV
# UAT, then ask permission, then:
cd src && docker compose up -d                 # PROD
```

### Environment Variables
None new.

---

## Risk Assessment

| Risk | Probability | Impact | Mitigation |
|------|-------------|--------|------------|
| BrandedThemeProvider (Wave 30.3) not yet shipped | Medium | Low | Graceful fallback to MUI primary. Page works without brand color. |
| Markdown sanitizer false-rejects valid bios | Low | Medium | Whitelist common Markdown patterns in unit tests; add escape hatch error message that points users to docs. |
| Slug auto-gen collides on common names ("john-smith") | Medium | Low | Form validation surfaces collision; admin manually disambiguates ("john-smith-2"). |
| Public endpoint enumeration via slug guessing | Low | Low | 404 not 403 for misses; rate-limit via Wave 28 filter. |
| HM photo URL points to dead/private resource | Medium | Low | Frontend Avatar fallback to initials. No server-side fetch validation. |
| Job page card adds layout regression | Low | Medium | Visual regression check via screenshot diff in E2E. |

---

## Success Criteria Verification

Mapped to spec.md §5:

1. **Admin creates HM in < 5 min** → manual UAT timing.
2. **Public page SEO meta tags present** → curl + DOM inspection in E2E.
3. **Job page shows/hides HM card** → E2E asserts.
4. **`accepts_direct_messages=false` ⇒ no CTA** → unit + E2E.
5. **Cross-tenant isolation** → E2E with two tenants.
6. **XSS rejection** → unit + integration.
7. **30-day adoption ≥ 10 HMs** → SQL count.
8. **30-day opt-in ≥ 1** → SQL count.

---

## Migration Path (Future Features)

### To Spec 028 (Async Interview Prep)
- Spec 028's interview prep page reads `JobPosting.hiring_manager_id` (already populated post-Wave-33). Adds a "Who you'll meet" section linking to `/m/{tenantSlug}/{hmSlug}`. No schema change required.

### To Spec 033 / D6 (Direct Messages)
- Spec 033 introduces `Conversation` + `Message` entities. The "Chat with hiring manager" stub button (Wave 030) gets wired to `POST /api/v1/conversations` (new in 033). Spec 033 reads `HiringManager.accepts_direct_messages=true` as a hard gate.
- Backward compat: stub copy *"launching in Wave 33"* is replaced with a real compose modal once 033 ships.

### To Future v2: HM claim flow
- The `user_id` FK is already present (nullable). v2 adds (a) admin "Invite HM to claim profile" button → emails the HM with a magic-link signup → links the HM's new `User` to `hiring_manager.user_id`; (b) `/settings/hiring-manager-profile` self-edit page for the HM.

**Backward Compatibility:**
- v1 HMs without `user_id` continue to work; admin remains the editor.
- Schema unchanged for v2.

---

## Open Questions / Deferred Decisions

**Resolved during planning:**
- [x] tenant-slug source → `Company.slug` (1:1 with tenant in current product).
- [x] Photo upload UX → defer to v2; v1 is URL-only.
- [x] Stub modal vs toast → modal (affords future expansion).
- [x] Multiple HMs per job → not in v1.
- [x] Soft delete strategy → `deleted_at` column, partial unique index, FK ON DELETE SET NULL on `JobPosting`.
- [x] HM directory across tenants → not in v1 (would break tenant isolation).

**Deferred to future features:**
- [ ] HM photo upload pipeline → Wave 33+.
- [ ] Recent talk/post links section → Wave 33+.
- [ ] Self-edit (claim flow) → Wave 33+.
- [ ] Public API surface for HM via OAuth2 → 030.1 if external demand.

---

## References

- [Feature Specification](./spec.md)
- [Strategy source](/home/unando/.openclaw/vault/knowledge/10_Projects/interview-me/strategy/2026-05-06-positioning-icp-narrative.md) §3.7, §4.4 #6
- [Project Constitution](../../.specify/memory/constitution.md)
- [Project Overview](../../.specify/memory/project-overview.md)
- Wave 4 — Company entity (`specs/...`); Wave 22 — JobPosting URL hierarchy; Wave 30.3 — BrandedThemeProvider.

---

## Sign-Off

**Planning Complete:** ✅ Yes
**Constitution Validated:** ✅ All applicable principles satisfied
**Ready for Implementation:** ✅ Yes

**Recommended Next Command:** `/speckit.tasks` (already produced — see `tasks.md`).

---

**Plan Version:** 1.0.0
**Last Updated:** 2026-05-06
**Estimated Implementation Time:** 2 days (16 hours)
