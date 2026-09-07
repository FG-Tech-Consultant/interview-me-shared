# Interview Me - E2E Test Suite

> **Not open source.** This repository is proprietary and source-available. You may read and study
> it to learn; you may not copy, modify, redistribute, deploy, or commercially use it. Full terms in
> the root [`LICENSE`](../LICENSE). · *PT-BR: pode ler pra aprender, não pode copiar nem usar.*

End-to-end test suite for the [Live Resume & Career Copilot](https://github.com/FG-Tech-Consultant/interview-me-prj) application.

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
│   │   ├── public-slug.spec.ts    # Public slug tests
│   │   ├── duplicate-slug.spec.ts # Duplicate slug tests
│   │   └── full-flow.spec.ts      # Full user flow tests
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
│   │   └── .auth/user.json   # Saved auth storage state (gitignored)
│   └── utils/                # Shared utilities
│       └── helpers.ts        # uniqueEmail, loginViaAPI, etc.
├── .specify/                 # Project documentation and specifications
└── specs/                    # Feature specifications
```

## Tech Stack

- **Language**: TypeScript (strict mode)
- **Test Framework**: Playwright ^1.58.2
- **Runtime**: Node.js
- **Package Manager**: npm
- **Target**: ES2022, ESNext modules
- **Path Aliases**: `@pages/*`, `@fixtures/*`, `@utils/*`

## Quick Start

### Prerequisites

- Node.js 20+
- The [Interview Me application](https://github.com/FG-Tech-Consultant/interview-me-prj) running on `http://localhost:8080`

### Setup

1. Install dependencies:
   ```bash
   npm install
   ```

2. Install Playwright browsers:
   ```bash
   npx playwright install
   ```

3. Ensure the main application is running:
   ```bash
   # In the interview-me-prj directory
   ./gradlew :sboot:bootRun
   ```

4. Run tests:
   ```bash
   npm test
   ```

## Running Tests

```bash
# All tests
npm test

# Specific suites
npm run test:smoke
npm run test:auth
npm run test:dashboard
npm run test:profile
npm run test:skills
npm run test:billing
npm run test:exports
npm run test:navigation
npm run test:public-profile
npm run test:full-flow

# Custom base URL
BASE_URL=http://localhost:8080 npm test

# View HTML report
npm run report
```

## Playwright Configuration

### Projects (Test Execution Groups)

| Project | Purpose | Auth Required | Dependencies |
|---------|---------|---------------|--------------|
| `setup` | Create auth storage state | N/A | None |
| `no-auth` | Smoke, auth, public-profile tests | No | None |
| `flow` | Full-flow, public-slug, duplicate-slug tests | Self-contained | None |
| `chromium` | All authenticated tests | Yes | `setup` |

### Timeouts

| Setting | Value |
|---------|-------|
| Test timeout | 60s |
| Expect timeout | 10s |
| Action timeout | 10s |
| Navigation timeout | 15s |

### Artifacts on Failure

- Traces: on first retry
- Screenshots: on failure only
- Video: retain on failure

## Page Objects

| Page Object | File | Key Methods |
|-------------|------|-------------|
| `LoginPage` | `LoginPage.ts` | `goto()`, `login()`, `expectPageLoaded()` |
| `RegisterPage` | `RegisterPage.ts` | `goto()`, `register()`, `expectPageLoaded()` |
| `DashboardPage` | `DashboardPage.ts` | `goto()`, `expectLoaded()`, `expectStatsCardsVisible()` |
| `ProfilePage` | `ProfilePage.ts` | `goto()`, `fillProfile()`, `save()`, `expectTabsVisible()` |
| `SkillsPage` | `SkillsPage.ts` | `goto()`, `expectLoaded()`, `expectEmptyState()` |
| `BillingPage` | `BillingPage.ts` | `goto()`, `expectLoaded()`, `expectBalanceVisible()` |
| `ExportsPage` | `ExportsPage.ts` | `goto()`, `expectLoaded()`, `expectExportHistoryVisible()` |

## Test Data

All centralized in `src/fixtures/test-data.ts`:

- **`TEST_USER`** — Default e2e test credentials
- **`TEST_PROFILE`** — Profile form data
- **`TEST_JOB`** — Job experience form data
- **`TEST_EDUCATION`** — Education form data
- **`TEST_SKILL`** — Skill form data
- **`ROUTES`** — All frontend routes (`/login`, `/dashboard`, `/profile`, etc.)
- **`API`** — All API endpoints (`/api/auth/login`, `/api/profiles`, etc.)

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

## Key Patterns

1. **Auth setup**: `auth.setup.ts` tries login first, falls back to register, saves storage state
2. **Test isolation**: `uniqueEmail()` generates per-test unique emails
3. **Backend tolerance**: `test.skip(!response.ok(), '...')` when backend is unavailable
4. **Selector strategy**: Prefer `getByRole()` > `getByLabel()` > `getByText()` > `locator()` fallback

## Related Projects

- **Main Application**: [`interview-me-prj`](https://github.com/FG-Tech-Consultant/interview-me-prj)
  - Spring Boot + React monolithic application (Java 21, PostgreSQL 18)
  - Runs on `http://localhost:8080` (default base URL for tests)

## External References

- **Confluence**: https://techfernandogomes.atlassian.net/wiki/spaces/INTME/overview?homepageId=310149424

## License

**Proprietary source-available — © 2026 Fernando Gomes / FG-Tech-Consultant. All rights reserved.**

Not open source. Read and learn: yes. Copy, modify, redistribute, deploy, or use commercially: no.
See the root [`LICENSE`](../LICENSE) — it controls this entire repository and overrides any
`"license"` value found in a `package.json`.
