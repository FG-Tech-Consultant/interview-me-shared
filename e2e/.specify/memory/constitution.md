<!--
Sync Impact Report (Version 1.0.0 - Initial Constitution):
- Version: N/A → 1.0.0 (MAJOR - Initial creation)
- Principles established:
  - Principle 1: Page Object Model (POM)
  - Principle 2: Test Isolation and Idempotency
  - Principle 3: Resilient Selectors
  - Principle 4: Graceful Degradation on Backend Unavailability
  - Principle 5: Centralized Test Data and Constants
  - Principle 6: TypeScript Strict Mode
  - Principle 7: Playwright Best Practices
  - Principle 8: Test Suite Organization
- Templates requiring updates: None (initial creation)
- Follow-up TODOs: None
-->

# Project Constitution

**Project Name:** Interview Me E2E Tests

**Version:** 1.0.0

**Ratification Date:** 2026-02-27

**Last Amended:** 2026-02-27

---

## Purpose

This constitution establishes the foundational principles, patterns,
and governance model for the Interview Me E2E Test project. This project
provides end-to-end test coverage for the
**Live Resume & Career Copilot** application using Playwright and
TypeScript. It lives as a sibling project to the main application and
validates user-facing behavior through browser automation.

---

## Related Projects

- **Main Application:** [`interview-me-prj`](https://github.com/FG-Tech-Consultant/interview-me-prj)
  - Sibling directory: `../interview-me-prj/`
  - Spring Boot + React monolithic application (Java 21, PostgreSQL 18)
  - Default base URL: `http://localhost:8080`
  - Project constitution: `../interview-me-prj/.specify/memory/constitution.md`

---

## Core Principles

### Principle 1: Page Object Model (POM)

**Statement:** Every page or major UI component MUST be represented by a
dedicated Page Object class in `src/pages/`. Tests MUST NOT contain
raw selectors or direct DOM interactions outside of Page Objects.

**Rationale:** POM centralizes selector logic, making tests readable
and maintainable. When the main application's UI changes, only the
Page Object needs updating — not every test file.

**Application:**
- One class per page/component in `src/pages/`
- Page Objects MUST expose typed `Locator` properties (readonly)
- Page Objects MUST provide action methods (`goto()`, `login()`,
  `fillProfile()`, `save()`) and assertion methods
  (`expectPageLoaded()`, `expectTabsVisible()`)
- Tests interact exclusively through Page Object methods and properties
- Page Objects MUST be re-exported from `src/pages/index.ts`
- Page Object classes SHOULD NOT exceed 150 lines; split into
  sub-components if larger

---

### Principle 2: Test Isolation and Idempotency

**Statement:** Each test MUST be independently runnable and produce the
same result regardless of execution order. Tests MUST NOT depend on
state created by other tests (except via Playwright's `dependencies`
for auth setup).

**Rationale:** Parallel execution, retries, and selective test runs
require isolated tests. Shared mutable state causes flaky tests and
debugging nightmares.

**Application:**
- Use `uniqueEmail()` helper to generate unique test users per test
- API-based user registration for test data setup (not UI-based)
- Auth state shared via Playwright storage state (`auth.setup.ts`)
- Tests MUST NOT assume data created by other tests exists
- Use `test.beforeEach()` for per-test setup, never `test.beforeAll()`
  for mutable state
- Clean test data strategies: unique identifiers per test run

---

### Principle 3: Resilient Selectors

**Statement:** Selectors MUST prefer accessibility-first locator
strategies. Raw CSS selectors and XPath MUST be avoided unless no
semantic alternative exists.

**Rationale:** Accessibility-based selectors (`getByRole`, `getByLabel`,
`getByText`) are more resilient to styling and markup changes, and they
validate that the application is accessible.

**Application:**
- **Preferred** (in order):
  1. `page.getByRole('button', { name: '...' })` — semantic role
  2. `page.getByLabel('Email Address')` — form labels
  3. `page.getByText('...')` — visible text
  4. `page.getByTestId('...')` — data-testid attribute (last resort)
- **Avoid:**
  - `page.locator('.MuiButton-root')` — framework-specific classes
  - `page.locator('#some-id')` — brittle IDs
  - XPath selectors
- When MUI components make semantic selectors impossible, use
  `page.locator('[role="..."]')` or class-based selectors as fallback,
  and add a `// TODO: improve selector` comment

---

### Principle 4: Graceful Degradation on Backend Unavailability

**Statement:** Tests MUST handle scenarios where the backend is
unavailable or returns unexpected responses. Tests SHOULD use
`test.skip()` with a descriptive message rather than failing with
cryptic errors when the backend is unreachable.

**Rationale:** E2E tests run against a live backend which may be down
during development. Graceful skipping provides clear feedback about
what is actually broken (backend vs. test logic).

**Application:**
- API setup calls MUST check response status before proceeding
- Use `test.skip(!response.ok(), 'Backend API unavailable')` pattern
- Smoke tests validate backend reachability before full suite runs
- Playwright config uses `projects` with `dependencies: ['setup']` to
  gate authenticated tests on successful auth setup
- Never `expect(response.ok()).toBeTruthy()` without a descriptive
  failure message

---

### Principle 5: Centralized Test Data and Constants

**Statement:** All test data, route paths, and API endpoints MUST be
defined in centralized fixture files (`src/fixtures/`). Tests MUST NOT
hardcode URLs, credentials, or route paths.

**Rationale:** Centralized constants ensure consistency, simplify
updates when routes change, and prevent typos across test files.

**Application:**
- `src/fixtures/test-data.ts` — Single source of truth for:
  - `TEST_USER` — Default test credentials
  - `TEST_PROFILE`, `TEST_JOB`, `TEST_EDUCATION`, `TEST_SKILL` —
    Domain test data
  - `ROUTES` — All application route paths
  - `API` — All API endpoint paths
- `src/utils/helpers.ts` — Shared utility functions:
  - `uniqueEmail()` — Generate isolated test emails
  - `loginViaAPI()`, `registerViaAPI()` — API-based auth helpers
  - `waitForPageReady()`, `expectRedirectToLogin()` — Common assertions
  - `debugScreenshot()` — Debugging aid
- Never hardcode `/login`, `/dashboard`, etc. in test files — use
  `ROUTES.login`, `ROUTES.dashboard`

---

### Principle 6: TypeScript Strict Mode

**Statement:** All code MUST be written in TypeScript with
`strict: true` enabled. Types MUST be explicit for function parameters
and return values. `any` type MUST NOT be used.

**Rationale:** Type safety prevents runtime errors, enables IDE
auto-completion, and serves as living documentation for test utilities
and Page Objects.

**Application:**
- `tsconfig.json` MUST include `"strict": true`
- Path aliases configured: `@pages/*`, `@fixtures/*`, `@utils/*`
- Page Object properties MUST use Playwright's `Locator` type
- Helper functions MUST have explicit return types
- Use `type` imports for Playwright types
  (`import { type Page, type Locator }`)

---

### Principle 7: Playwright Best Practices

**Statement:** Tests MUST follow Playwright's recommended patterns for
waiting, assertions, and browser interaction. Arbitrary
`waitForTimeout()` calls MUST be minimized and justified with a comment
when used.

**Rationale:** Playwright's auto-waiting mechanisms are more reliable
than manual timeouts. Proper waiting strategies reduce flakiness.

**Application:**
- Prefer `waitForLoadState('networkidle')` over `waitForTimeout()`
- Use Playwright's built-in `expect()` with auto-retry
  (e.g., `toBeVisible()`, `toHaveURL()`, `toHaveValue()`)
- Set explicit timeouts in config:
  - `timeout: 30_000` (test timeout)
  - `expect.timeout: 10_000` (assertion timeout)
  - `actionTimeout: 10_000` (click/fill timeout)
  - `navigationTimeout: 15_000` (navigation timeout)
- Capture traces on first retry (`trace: 'on-first-retry'`)
- Screenshots on failure (`screenshot: 'only-on-failure'`)
- Video on failure (`video: 'retain-on-failure'`)
- Use headless mode by default (`headless: true`)
- When `waitForTimeout()` is unavoidable (e.g., animation settling),
  add a comment explaining why

---

### Principle 8: Test Suite Organization

**Statement:** Tests MUST be organized by feature domain, with clear
separation between authenticated and unauthenticated test flows.
Playwright projects MUST enforce this separation.

**Rationale:** Organized test suites enable targeted execution (run only
auth tests, only smoke tests), clear CI/CD pipelines, and easier
maintenance.

**Application:**
- **Directory structure:**
  ```
  src/
  ├── tests/           # All test spec files
  │   ├── smoke.spec.ts
  │   ├── auth.spec.ts
  │   ├── auth.setup.ts
  │   ├── dashboard.spec.ts
  │   ├── profile.spec.ts
  │   ├── skills.spec.ts
  │   ├── billing.spec.ts
  │   ├── exports.spec.ts
  │   ├── navigation.spec.ts
  │   └── public-profile.spec.ts
  ├── pages/           # Page Object classes
  ├── fixtures/        # Test data and constants
  └── utils/           # Shared helper functions
  ```
- **Playwright projects:**
  - `setup` — Auth setup (runs first, creates storage state)
  - `no-auth` — Unauthenticated tests (smoke, auth, public-profile)
  - `chromium` — Authenticated tests (depend on `setup`)
- **npm scripts** MUST exist for each suite:
  `npm run test:smoke`, `npm run test:auth`, etc.
- One `test.describe()` block per logical feature area per file
- Test file naming: `{feature}.spec.ts`

---

## Governance

### Amendment Procedure

1. Proposed amendments MUST be submitted as a pull request modifying
   this constitution
2. Amendments MUST include rationale explaining the change necessity
3. `CONSTITUTION_VERSION` MUST be incremented following semantic
   versioning:
   - **MAJOR**: Breaking changes to principles or governance
   - **MINOR**: New principles added or existing ones significantly
     expanded
   - **PATCH**: Clarifications, wording improvements, typo fixes
4. `LAST_AMENDED` date MUST be updated
5. Sync Impact Report comment MUST be updated

### Versioning Policy

This constitution follows semantic versioning (MAJOR.MINOR.PATCH).
Each version change MUST be documented in the Sync Impact Report
comment at the top of this file.

### Compliance and Review

- New test files MUST follow established Page Object and data
  centralization patterns
- PR reviews SHOULD validate alignment with these principles
- When the main application adds new pages/features, corresponding
  Page Objects and test specs SHOULD be created in this project

### Dependent Artifacts

The following files MUST remain synchronized with this constitution:

- `playwright.config.ts` — Test runner configuration
- `src/fixtures/test-data.ts` — Centralized test data
- `src/pages/index.ts` — Page Object exports
- `src/utils/helpers.ts` — Shared utilities

---

## Ratification

This constitution was ratified on 2026-02-27 as version 1.0.0 to
establish the foundational governance and technical principles for the
Interview Me E2E Test project.

**Signatories:** Project Creator

**Status:** Active
