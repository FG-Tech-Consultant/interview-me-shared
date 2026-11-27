# E2E agent instructions

Read [`../AGENTS.md`](../AGENTS.md), then [`CLAUDE.md`](CLAUDE.md) explicitly for the existing Playwright conventions, selectors, test data and privacy rules. This file makes those task-specific instructions discoverable to Codex without duplicating the manual. Parent delivery-scope and runtime guidance applies here too.

- Read `.specify/memory/constitution.md` and `.specify/memory/project-overview.md` in this directory before implementing tests. Use existing POMs under `src/pages/` and relative URLs that preserve `/interviewme-app/`.
- Use npm + Playwright here. Commands and their recorded verification status live in [`../docs/ai/verified-commands.md`](../docs/ai/verified-commands.md); actual scripts live in [`package.json`](package.json). `TEST_ENV=dev npm run test:smoke` needs a live DEV stack and installed browsers. `npx tsc --noEmit` checks TypeScript when dependencies are available.
- Never run data-creating tests against PROD. For local targets, inspect `playwright.config.ts` and use `TEST_ENV=local` or an explicit `BASE_URL`; the default is hosted DEV.
- The application is [`../src/`](../src/). The legacy `../interview-me-prj/` path in `CLAUDE.md` is historical, and the application is not assumed to be running locally.
- Claude slash commands and file-editing tool prescriptions are not Codex tools. Use available tools to read and make targeted edits, preserve unrelated changes, and follow Speckit templates manually when a workflow is required.
