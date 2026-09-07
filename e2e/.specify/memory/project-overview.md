# Project Overview: Interview Me E2E Tests

**Project Name:** Interview Me E2E Tests
**Type:** End-to-End Test Suite
**Last Updated:** 2026-02-27
**Repository:** https://github.com/FG-Tech-Consultant/interview-me-test-prj

---

## Purpose

This project contains the end-to-end (E2E) test suite for the
**Live Resume & Career Copilot** application (aka "Interview Me").
Tests are written in TypeScript using Playwright, following the
Page Object Model (POM) pattern.

---

## Related Projects

- **Main Application:** [`interview-me-prj`](https://github.com/FG-Tech-Consultant/interview-me-prj)
  - Sibling directory: `../interview-me-prj/`
  - Spring Boot + React monolithic application (Java 21, PostgreSQL 18)
  - Runs on `http://localhost:8080` (default base URL for tests)
  - Project documentation: `../interview-me-prj/.specify/memory/`
  - Constitution: `../interview-me-prj/.specify/memory/constitution.md`

---

## Tech Stack

- **Language:** TypeScript (strict mode)
- **Test Framework:** Playwright ^1.58.2
- **Runtime:** Node.js
- **Package Manager:** npm
- **Target:** ES2022, ESNext modules
- **Path Aliases:** `@pages/*`, `@fixtures/*`, `@utils/*`

---

## Project Structure

```
interview-me-test-prj/
├── playwright.config.ts      # Playwright configuration
├── package.json              # Dependencies and npm scripts
├── tsconfig.json             # TypeScript config (strict mode)
├── src/
│   ├── tests/                # Test spec files
│   │   ├── auth.setup.ts     # Auth setup (creates storage state)
│   │   ├── smoke.spec.ts     # Health/reachability checks
│   │   ├── auth.spec.ts      # Login/register flows
│   │   ├── dashboard.spec.ts # Dashboard page tests
│   │   ├── profile.spec.ts   # Profile CRUD tests
│   │   ├── skills.spec.ts    # Skills management tests
│   │   ├── billing.spec.ts   # Billing/coins tests
│   │   ├── exports.spec.ts   # Export generation tests
│   │   ├── navigation.spec.ts# Sidebar navigation tests
│   │   └── public-profile.spec.ts # Public profile tests
│   ├── pages/                # Page Object Model classes
│   │   ├── index.ts          # Re-exports all Page Objects
│   │   ├── LoginPage.ts
│   │   ├── RegisterPage.ts
│   │   ├── DashboardPage.ts
│   │   ├── ProfilePage.ts
│   │   ├── SkillsPage.ts
│   │   ├── BillingPage.ts
│   │   └── ExportsPage.ts
│   ├── fixtures/             # Centralized test data
│   │   ├── test-data.ts      # TEST_USER, ROUTES, API constants
│   │   └── .auth/user.json   # Saved auth storage state
│   └── utils/                # Shared utilities
│       └── helpers.ts        # uniqueEmail, loginViaAPI, etc.
├── test-results/             # Test artifacts (screenshots, videos)
└── .specify/                 # Speckit framework
    ├── memory/               # Constitution, project overview
    └── templates/
```

---

## Playwright Configuration

### Projects (Test Execution Groups)

| Project | Purpose | Auth Required | Dependencies |
|---------|---------|---------------|--------------|
| `setup` | Create auth storage state | N/A | None |
| `no-auth` | Smoke, auth, public-profile tests | No | None |
| `chromium` | All authenticated tests | Yes | `setup` |

### Timeouts

| Setting | Value |
|---------|-------|
| Test timeout | 30s |
| Expect timeout | 10s |
| Action timeout | 10s |
| Navigation timeout | 15s |

### Artifacts on Failure

- Traces: on first retry
- Screenshots: on failure only
- Video: retain on failure

---

## Page Objects

| Page Object | File | Key Methods |
|-------------|------|-------------|
| `LoginPage` | `LoginPage.ts` | `goto()`, `login()`, `expectPageLoaded()` |
| `RegisterPage` | `RegisterPage.ts` | `goto()`, `register()`, `expectPageLoaded()` |
| `DashboardPage` | `DashboardPage.ts` | `goto()`, `expectLoaded()`, `expectStatsCardsVisible()`, `expectQuickActionsVisible()` |
| `ProfilePage` | `ProfilePage.ts` | `goto()`, `fillProfile()`, `save()`, `expectTabsVisible()`, `switchToWorkExperience()` |
| `SkillsPage` | `SkillsPage.ts` | `goto()`, `expectLoaded()`, `expectEmptyState()` |
| `BillingPage` | `BillingPage.ts` | `goto()`, `expectLoaded()`, `expectBalanceVisible()` |
| `ExportsPage` | `ExportsPage.ts` | `goto()`, `expectLoaded()`, `expectExportHistoryVisible()` |

---

## Test Data (Centralized)

All in `src/fixtures/test-data.ts`:

- **`TEST_USER`** — Default e2e test credentials (`e2e-test@interview-me.dev`)
- **`TEST_PROFILE`** — Profile form data
- **`TEST_JOB`** — Job experience form data
- **`TEST_EDUCATION`** — Education form data
- **`TEST_SKILL`** — Skill form data (TypeScript, Languages, depth 4)
- **`ROUTES`** — All frontend routes (`/login`, `/dashboard`, `/profile`, etc.)
- **`API`** — All API endpoints (`/api/auth/login`, `/api/profiles`, etc.)

---

## Helper Utilities

All in `src/utils/helpers.ts`:

| Function | Purpose |
|----------|---------|
| `uniqueEmail(prefix)` | Generate unique email for test isolation |
| `loginViaAPI(page, email, password)` | Login via API, return JWT |
| `registerViaAPI(page, email, password, tenant)` | Register via API, return JWT |
| `setAuthAndNavigate(page, token, route)` | Set JWT in localStorage and navigate |
| `waitForPageReady(page)` | Wait for `networkidle` state |
| `expectRedirectToLogin(page)` | Assert redirect to login page |
| `debugScreenshot(page, name)` | Save debug screenshot |

---

## Test Suites

| Suite | File | Tests | Auth |
|-------|------|-------|------|
| Smoke | `smoke.spec.ts` | Homepage redirect, login/register render, API health | No |
| Auth | `auth.spec.ts` | Login success/failure, register success/duplicate, auth navigation, protected routes | No |
| Dashboard | `dashboard.spec.ts` | Welcome heading, stats cards, public profile card, quick actions, navigation | Yes |
| Profile | `profile.spec.ts` | Page load, tabs, form fields, edit/save, persistence, required fields | Yes |
| Skills | `skills.spec.ts` | Page load, empty state handling, renders without errors | Yes |
| Billing | `billing.spec.ts` | Page load, content rendering, sidebar navigation | Yes |
| Exports | `exports.spec.ts` | Page load, new export button, history, dialog open/fields/cancel | Yes |
| Navigation | `navigation.spec.ts` | Sidebar nav to all pages, back button, no JS errors | Yes |

---

## Running Tests

```bash
# All tests
npm test

# Specific suite
npm run test:smoke
npm run test:auth
npm run test:dashboard
npm run test:profile
npm run test:skills
npm run test:billing
npm run test:exports
npm run test:navigation
npm run test:public-profile

# Custom base URL
BASE_URL=http://localhost:8080 npm test

# View HTML report
npm run report
```

---

## Key Patterns

1. **Auth setup**: `auth.setup.ts` tries login first, falls back to
   register, saves storage state to `src/fixtures/.auth/user.json`
2. **Test isolation**: `uniqueEmail()` generates per-test unique emails
3. **Backend tolerance**: `test.skip(!response.ok(), '...')` when
   backend is unavailable
4. **Selector strategy**: Prefer `getByRole()` > `getByLabel()` >
   `getByText()` > `locator()` fallback

---

## External References

- **Confluence:** https://techfernandogomes.atlassian.net/wiki/spaces/INTME/overview?homepageId=310149424
