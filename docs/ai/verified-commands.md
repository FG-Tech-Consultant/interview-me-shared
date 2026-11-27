# Verified Commands & Feedback Loop

> **Best used when:** you are about to build, test, lint, or run anything, and need a command that is known to work.
> **Read before editing:** any code — this is how you self-check your change.
> **Related docs:** [`README.md`](./README.md) · [`golden-examples.md`](./golden-examples.md) · root [`AGENTS.md`](../../AGENTS.md)
> **Last verified:** 2026-09-25 (against `appVersion=1.92.0`, Java 21) — build/test/deploy rows re-run on the app VPS; earlier rows keep their 2026-07-07 status

Every command below was **executed during harness creation** and labeled. `[verified]` = ran clean here. `[verified in CI]` = fails locally only due to this environment, passes in the CI workflow. `[unverified: …]` = not run, reason given. Re-verify and bump the date if you change build/test tooling.

## Source of truth for commands

The CI workflows are the canonical command set — mirror them, don't invent flags:
- `.github/workflows/app-ci.yml` — backend build
- `.github/workflows/e2e-ci.yml` — e2e typecheck
- `.github/workflows/mcp-ci.yml` — mcp build

## Backend (`src/`, Gradle — never Maven)

| Purpose | Command (run from `src/`) | Status |
|---|---|---|
| Compile Java (all modules) | `./gradlew :backend:classes :sboot:compileJava :ai-chat:classes :billing:classes -x test --no-daemon` | `[verified]` — BUILD SUCCESSFUL |
| Build boot jar | `./gradlew :sboot:bootJar -x test --no-daemon` | `[verified — jar produced]` — Java compile + packaging succeed and emit `sboot/build/libs/sboot-<ver>.jar` (~129 MB). In THIS sandbox the *full* run then trips on env-only issues: root-owned `*/build` dirs (`sudo chown -R $USER src/*/build`), a Gradle metadata-cache write (`Bad file descriptor` on the workspace mount), and the bundled `:frontend:npmInstall` subprocess being killed (exit 243). None are code failures — CI (`app-ci.yml`, Java 21) runs the full jar green. |
| Run tests | `./gradlew test` | `[unverified: not run]` — but a real suite exists: **~86–100 JUnit files** under `src/backend/src/test/java` (unit in `service/`, `mapper/`, `controller/`; integration `*IntegrationTest.java` extend `AbstractIntegrationTest`). |
| Single test class | `./gradlew :backend:compileJava :backend:test --tests 'com.interviewme.service.BeyondWorkContextTest' --no-daemon -q` | `[verified 2026-09-25]` — 13 tests green in ~1 min (first run downloads Gradle 8.5). Results land in `backend/build/test-results/test/TEST-*.xml`. |
| Run app locally | `./gradlew :sboot:bootRun` | `[unverified: needs Postgres+pgvector and the claude-proxy on :3457]` |
| Docker image | `bash buildImage.sh X.Y.Z` | `[verified 2026-09-25]` — jar in ~1m20s (frontend `npmBuild` included), image ~15s. On the app VPS the daemon socket is root-only and `~/.docker/buildx` is root-owned, so a plain `docker build` used to die with `open ~/.docker/buildx/.lock: permission denied` *after* the jar; the script now falls back to `sudo docker` and also tags `:latest`. Still clear `src/sboot/build/libs/` first (stale-jar incident v1.58.0). |
| Deploy DEV | `cd src/others/docker && sed -i 's/^IM_APP_VERSION=.*/IM_APP_VERSION=X.Y.Z/' .env && sudo docker compose up -d interview-me-app` | `[verified 2026-09-25]` — UP in ~30s; check `curl -s :8081/actuator/info` and the boot log line `promptTemplateHash=…` when the prompt changed. |
| Deploy PROD | `cd src && sed -i 's/^IM_APP_VERSION=.*/IM_APP_VERSION=X.Y.Z/' .env && sudo docker compose -p interview-me-prj up -d app` | `[verified 2026-09-25]` — the compose project name is **not** in `.env`; pass `-p interview-me-prj` or compose creates a second stack. ~30s of downtime. Afterwards only `GET /actuator/{health,info}` (Rule 4). |

Java toolchain: **openjdk 21** (`app-ci.yml` pins temurin 21). Framework: **Spring Boot 3.4.2** (`settings.gradle.kts`).

## Chat prompt / guardrail changes (DEV only)

| Purpose | Command | Status |
|---|---|---|
| Throwaway tenant + fixture + visitor + consent on DEV | `cd specs/052-hypothetical-guardrail-eval && python3 run.py setup` | `[verified 2026-09-25]` — writes gitignored `state.json`; ~40s incl. embeddings |
| Run the eval set against one variant | `python3 run.py run --provider openai --variant V3_CANDIDATE_REPRESENTATION` | `[verified 2026-09-07 for V0–V2]` — V3 + cases H1–H5 added 2026-09-25; single-turn |
| Multi-turn escalation replay through the real DEV pipeline | `python3 evaluation-kit-replay-2026-09-25/dev_replay.py` | `[verified 2026-09-25]` — 3 variants × 5 turns ≈ 4 min |
| Replay an exact PROD payload through the proxy with another model | `python3 evaluation-kit-replay-2026-09-25/live_variant.py v3 claude-opus-5` | `[verified 2026-09-25]` — needs `req_<id>.json` from `visitor_chat_log.llm_request` |

Full method and the reasons behind it: [`guardrail-eval-playbook.md`](./guardrail-eval-playbook.md).

## Frontend (`src/frontend/`, npm + Vite)

| Purpose | Command (run from `src/frontend/`) | Status |
|---|---|---|
| Typecheck | `npx tsc --noEmit` | `[verified]` — exit 0 |
| Build | `npm run build` (`tsc && vite build`) | `[unverified: vite step not run]` — the `tsc` half is verified above |
| Lint | `npm run lint` | `[verified]` — passes clean (0 problems). Config: `src/frontend/.eslintrc.cjs` (ESLint 8, legacy format), added 2026-07-07. `react-hooks/rules-of-hooks` + `exhaustive-deps` are ON (errors); noisy stylistic / `any` rules are relaxed for the legacy tree — tighten incrementally. Intentional dep-array escapes use inline `// eslint-disable-next-line react-hooks/exhaustive-deps`. |
| Dev server | `npm run dev` | `[unverified: not run]` |

## E2E (`e2e/`, Playwright — never against PROD)

| Purpose | Command (run from `e2e/`) | Status |
|---|---|---|
| Typecheck | `npx tsc --noEmit` | `[verified]` — exit 0 |
| Smoke (DEV) | `TEST_ENV=dev npx playwright test smoke.spec.ts` | `[unverified: needs live DEV + browsers installed]` — default target is DEV |
| Single suite | `npm run test:auth` (see `package.json` for the full `test:*` list) | `[unverified: not run]` |

🚨 **NEVER** run any data-creating spec against PROD (`TEST_ENV=prod`). Only `GET /actuator/info` and `GET /actuator/health` are allowed against PROD. Rationale: root `CLAUDE.md` → "PROD-deploy gating rules → Rule 4".

## MCP server (`mcp/`, npm + tsc)

| Purpose | Command (run from `mcp/`) | Status |
|---|---|---|
| Typecheck | `npm run typecheck` (`tsc --noEmit`) | `[verified]` — exit 0 |
| Build | `npm run build` (`tsc`) | `[verified]` — exit 0, emits `mcp/dist/*.js` |

## Known doc drift

| Claim | Where | Reality (source of truth) | Status |
|---|---|---|---|
| "Spring Boot 4.x + Java 25" | canonical memory docs, OVERVIEW, CLAUDE | **Spring Boot 3.4.2, Java 21** (`src/settings.gradle.kts`, root `build.gradle.kts` toolchain, `app-ci.yml`) | ✅ **fixed 2026-07-07** in the living docs (`.specify/memory/*`, `OVERVIEW.md`, `CLAUDE.md`, `e2e/.specify/memory/*`, `.specify/README.md`). Historical `specs/*` snapshots left as-is. |
| `src/.specify/memory/...` paths | CLAUDE.md, README.md, `.claude/agents/*`, ADR-007 | Memory lives at workspace-root **`.specify/memory/`** — there is no `src/.specify/`. Specs live at root **`specs/`**, not `src/specs`. | ✅ **fixed 2026-07-07** in those live files. Historical `specs/018-*` refs left as-is. |
| "currently v1.39.0 PROD" / "PROD floor v1.57.0" | `src/AGENTS.md`, OVERVIEW.md | Version is `src/gradle.properties:appVersion` — always read it live, never trust a doc | To Confirm (numbers rot every release; left intentionally) |
| `legal` i18n namespace | `src/frontend/src/i18n.ts` | Imported + in `resources` but missing from the `ns: [...]` array — minor | To Confirm |

> Maintenance: version numbers rot on every release. This file deliberately does **not** hardcode the current version — it points at `gradle.properties`. Only re-verify the drift table when tooling (JDK/Spring/build) actually changes.
