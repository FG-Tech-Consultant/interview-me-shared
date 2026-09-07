# Project Instructions

> **AI agents — start here:** the workspace harness hub is [`../docs/ai/README.md`](../docs/ai/README.md); verified commands are in [`../docs/ai/verified-commands.md`](../docs/ai/verified-commands.md). For e2e specifically, follow the POM + relative-path + DEV-only rules below.

## Build System

**This project uses npm + Playwright, NOT Gradle/Maven!**
- Install: `npm install`
- Run all tests: `npm test`
- Run specific suite: `npm run test:smoke`, `npm run test:auth`, etc.
- View report: `npm run report`
- NEVER use `mvn`, `mvnw`, or `gradlew` commands in this project

## Speckit Workflow

This project uses the `.specify/` framework for feature development.

### Before Starting Any Task

1. **Read `.specify/memory/project-overview.md`** - Project goals, architecture, current features
2. **Read `.specify/memory/constitution.md`** - Project rules and constraints
3. **Check `.specify/memory/`** - Additional context
4. **Check `.specify/templates/`** - Document structures

### For Simple Tasks (bugs, small changes)

1. Create feature dir: `.specify/scripts/bash/create-new-feature.sh --skip-branch "description"`
2. Write minimal spec.md, plan.md, tasks.md in `specs/[N]-[name]/`
3. Implement and report changes
4. User handles git

### For Complex Tasks

Use full workflow:
1. /speckit.specify - requirements
2. /speckit.plan - technical design
3. /speckit.tasks - task breakdown
4. /speckit.implement - execution

### If Unsure

1. Check `.specify/memory/` first
2. Check existing `specs/` for examples
3. Ask user for clarification

### Rules

- No git operations (user handles branching/commits)
- Always check constitution before implementing
- Keep documentation minimal but clear

## Autonomy Rules
- Do NOT ask for confirmation before file operations
- Do NOT ask "should I proceed?" - just proceed
- Only stop if there's an actual error
- Run all commands without asking permission

## File Editing Rules - IMPORTANT

**To avoid "file modified" errors, follow this hierarchy:**

1. **For small targeted changes (1-2 lines):**
   - Use `sed -i` commands directly via Bash tool
   - No Read required, no approval needed, fast and reliable

2. **For medium changes (3-10 lines):**
   - Read file once, then use Write tool to rewrite entire file
   - Write tool is more reliable than Edit tool

3. **For large structural changes:**
   - Use Write tool to rewrite entire sections
   - Don't try multiple Edit operations on same file

4. **NEVER:**
   - Use Edit tool repeatedly on same file in one session
   - Wait for "confirmation" between edits (conflicts with autonomy)
   - Use Read -> Edit pattern if you just read the file
   - Let "file modified" errors block you - switch to sed/Write instead

## Playwright/TypeScript Guidelines

### Page Object Model (POM)

- Every page MUST have a Page Object class in `src/pages/`
- Page Objects expose typed `Locator` properties (readonly)
- Page Objects provide action methods (`goto()`, `login()`, `fillProfile()`) and assertion methods (`expectPageLoaded()`)
- Tests interact exclusively through Page Object methods
- Page Objects re-exported from `src/pages/index.ts`
- Page Object classes SHOULD NOT exceed 150 lines

### Selector Strategy (in order of preference)

1. `page.getByRole('button', { name: '...' })` - semantic role
2. `page.getByLabel('Email Address')` - form labels
3. `page.getByText('...')` - visible text
4. `page.getByTestId('...')` - data-testid (last resort)
5. **AVOID:** `.MuiButton-root`, `#some-id`, XPath selectors

### Test Data

- All test data in `src/fixtures/test-data.ts` (TEST_USER, ROUTES, API)
- Shared helpers in `src/utils/helpers.ts` (uniqueEmail, loginViaAPI, etc.)
- Never hardcode URLs, credentials, or route paths in test files

### Test Patterns

- Use `uniqueEmail()` for test isolation
- Use `test.skip(!response.ok(), '...')` for backend unavailability
- Prefer `waitForLoadState('networkidle')` over `waitForTimeout()`
- Use Playwright's built-in `expect()` with auto-retry
- TypeScript strict mode (`strict: true`)

## Related Projects

- **Main Application:** `../interview-me-prj/`
  - Spring Boot + React monolithic application
  - Must be running on `http://localhost:8080` for tests to pass
  - See `../interview-me-prj/.specify/memory/` for app documentation

## 🚨 PROHIBITED: TEST_ENV=prod for E2E specs

**NEVER run `TEST_ENV=prod npx playwright test ...` on any spec that creates or modifies data.** Allowed `TEST_ENV=prod` usage is limited to specs that hit ONLY:
- `GET /actuator/info`
- `GET /actuator/health`

Rationale: every other spec calls `registerCompanyAdminViaAPI`, `uniqueEmail`, or similar helpers that **create real tenants, real users, and consume real LLM tokens in PROD**. The teardown only cleans `e2e-*` accounts and frequently misses `ai-*`, `oauth-*`, `wiz-*`, `slug-*`, etc. Test rows in `llm_usage_event` are NEVER cleaned and skew billing/cost telemetry permanently.

**Default target: DEV.** For PROD validation post-deploy, use `curl https://apps.fhgomes.com/interviewme-app/actuator/info` (one-liner, read-only). For end-to-end product validation post-promotion, use the browser manually.

If you ever need to add a "PROD smoke" spec, hard-code `expect(BASE_URL).toContain('dev')` at the top so it cannot run accidentally against PROD.

Incident reference: 2026-05-09 02:46 UTC — `TEST_ENV=prod npx playwright test smoke job-ai-generate-description job-ai-suggest-salary` polluted PROD with 5 test tenants + 2 llm_usage_event rows.

## 🚨 Data exposure review before widening access (MANDATORY)

This repo stores and analyses **chat transcripts from real visitors** of the public
profile — names, employers, job titles and verbatim messages. That is third-party
personal data under LGPD. Visitors consented to talk to the chatbot, **not** to be
committed to a repository that other people can read.

**Before any of these, run the `data-exposure-review` skill and act on its findings:**

- granting a person repo access, or making the repo public
- publishing an artifact, doc or post built from repo content
- committing anything derived from `chat_message`, `visitor`, `rag_audit`,
  `visitor_chat_log`, or any eval/export output built from them
- opening a PR to a fork or an external remote

The repo being *private* is not a control: a collaborator reads the **entire history**,
not just the current tree, so deleting a file in a later commit remediates nothing.

**Hard rule for analysis work:** raw transcripts stay in the database or the Obsidian
vault. What goes into git is **aggregated or pseudonymised** — counts, categories, and
examples as `Visitor A (student)`. Never commit a first name next to an employer; that
pair alone identifies someone.

