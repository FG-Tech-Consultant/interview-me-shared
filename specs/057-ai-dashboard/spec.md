# Spec 057 — AI dashboard (costs, quality, security) + Jev guard in test mode

Status: in progress (2026-11-24). Owner request (Fernando, 2026-11-24): a mini dashboard inside the admin area,
three tabs, made to be shown in presentations: the numbers, where they come from, which framework we use and why,
and which market / open-source alternatives exist. Plus a separate Jev flow, enabled only by test-mode checkboxes,
with the code ready before the Jev account exists.

## Scope
- **Page** `/admin/ai-dashboard` (`RequireAdmin`), sidebar item for ADMIN, period selector 7 / 30 / 90 days, three tabs.
- **Costs tab**: total messages, total cost, avg cost per conversation, messages per conversation, avg input/output
  tokens; by strategy (which costs more/less, which is slower); by pipeline stage (where time and cost go); by model/provider.
- **Quality tab**: RAGAS-style scores from `rag_audit` (faithfulness, relevance, groundedness, context precision/recall,
  claims supported) per strategy and per prompt revision; refusal rate; coverage (how many turns were judged).
- **Security tab**: guardrail layers in place, test-mode status (public flag!), guardrail-disabled turns, injection-pattern
  hits on visitor messages (counts by category, never text), refusals, guard classifier verdicts (Jev, later Prompt Guard).
- **Every tab** ends with an "About these numbers" card: data source (table/columns), how it is computed, the framework
  we use and why, the market / open-source alternatives (one line each), and what is estimated vs measured.
- **Jev flow** (test mode only): checkboxes `jevGuard` (observe) and `jevEnforce` (block the answer when Jev says
  malicious). Disabled until `INTERVIEWME_JEV_*` is configured; without a key the verdict is `unavailable` and the
  chat answer is never affected.

## Non-goals
- No transcript text on the dashboard (LGPD rule: aggregates and categories only).
- No new writes from the dashboard; no eval runs triggered from it.
- No training of a model here (Spec 055 Phases 3–4).

## Contracts (frozen before fan-out — a lane that needs to deviate stops and reports)

### HTTP (all `GET`, admin-only: `/api/admin/**` is `hasRole("ADMIN")`; `@Transactional(readOnly = true)`)
| Endpoint | Lane | Query |
|---|---|---|
| `/api/admin/ai-dashboard/costs` | A | `days` (int, default 30, clamp 1..365) |
| `/api/admin/ai-dashboard/quality` | B | `days` |
| `/api/admin/ai-dashboard/security` | C | `days` |

Scope: reuse `LlmTelemetryService.resolveScope(null, tenantId)` / `canUsePlatformScope(tenantId)` — platform-wide for
the platform tenant, own tenant otherwise; echo `scope` in every response. Each response carries `days`, `scope`,
`generatedAt` and an `estimates: string[]` list (which figures are estimated and why).

### Frontend
- Shell (orchestrator): `src/pages/admin/AiDashboardPage.tsx`, route, sidebar, i18n namespace registration.
- Tabs: `src/components/ai-dashboard/{CostsTab,QualityTab,SecurityTab}.tsx`, each `export default function X({ days }: { days: number })`.
- API clients: `src/api/aiDashboard{Costs,Quality,Security}Api.ts` using `apiClient` from `./client`.
- i18n namespaces (en + pt-BR, files pre-created empty by the shell): `aiDashboardCosts`, `aiDashboardQuality`, `aiDashboardSecurity`.
- Test ids: `ai-dashboard-tab-{costs|quality|security}` (shell), `ai-dashboard-{costs|quality|security}-panel` (root of each tab),
  `ai-dashboard-{costs|quality|security}-about` (the About card).
- Charts: `recharts` (already a dependency). No new npm dependency.

### Jev verdict in the RAG trace (Lane D writes, Lane C reads)
`RagTrace` → persisted in `rag_audit.trace` (jsonb) under key `guard`, an object keyed by provider:
```json
"guard": { "jev": { "verdict": "allow|block|unavailable", "score": 0.0, "label": "string|null",
                    "latencyMs": 0, "enforced": false, "reason": "string|null" } }
```
`enforced=true` only when `jevEnforce` was on AND the verdict was `block` (the answer was replaced by the canned refusal).

## File ownership
| Lane | Owns |
|---|---|
| Shell (orchestrator) | `AiDashboardPage.tsx`, `App.tsx`, `Sidebar.tsx`, `i18n.ts`, `locales/*/common.json` (nav key), `locales/*/aiDashboard.json`, version files, this spec |
| A — costs | `backend/.../aidashboard/costs/**`, its tests, `CostsTab.tsx`, `aiDashboardCostsApi.ts`, `locales/*/aiDashboardCosts.json` |
| B — quality | `backend/.../aidashboard/quality/**`, its tests, `QualityTab.tsx`, `aiDashboardQualityApi.ts`, `locales/*/aiDashboardQuality.json` |
| C — security | `backend/.../aidashboard/security/**`, its tests, `SecurityTab.tsx`, `aiDashboardSecurityApi.ts`, `locales/*/aiDashboardSecurity.json` |
| D — Jev | `ChatRequest`, `ChatService`, `RagTrace`, `RagTraceDto`, `backend|ai-chat/.../guard/jev/**`, `application.yml` (guard section), both compose files (env passthrough), `ChatPanel.tsx`, `ChatWidget.tsx`, `useChat.ts`, `chatApi.ts`, `ChatTraceConsole.tsx`, `types/chat.ts`, `locales/*/chat.json`, its tests |

## Traps
- T-1 [all] Agents run no state-changing git, no image build, no deploy, no `sudo`, no `npm install`.
- T-2 [A,B,C,D] Gradle in a shared tree: run only your own `--tests` classes and count results from XML in a private
  dir (init script redirecting `reports.junitXml.outputLocation`), never trust a sibling's `build/test-results`.
- T-3 [A] `llm_usage_event` for `provider=codex` stores `output_tokens=0` and no price (ai-ledger spec 007). Show it as
  estimated (calibration in `/var/opt/workspaces/ai-ledger/specs/007-openai-codex-pricing/spec.md`), never as $0.
- T-4 [A,B] Strategy = `coalesce(requested_strategy, resolved_path)`; stage timings live in `rag_audit.trace->'stageLatencies'`.
- T-5 [B] PROD has 0 judged rows; DEV has ~107. The tab must render an honest empty state ("no judged turns in the period").
- T-6 [C] Counting injection patterns over `chat_message.content` must never return or log the text; categories + counts only.
- T-7 [C] Test mode is public on PROD since v1.95.3 (`interviewme.chat.public-test-mode`); show it as a risk row.
- T-8 [D] Jev API shape is not verified (no account). Mark the client `[não verificado]`, keep it behind a config
  contract, and make every failure path `unavailable`.

## Status (2026-11-24)
Shipped in **v1.96.0**, DEV and PROD. Commits: shell `2a8fc2f`, lane C `506a25c`, lane D `47875a0`, lane B `56668d1`,
lane A `1cb3777`, release `76dcc59`. Gate: 1112 backend tests green, DEV smoke 5 passed, three tabs rendered headless
(pt-BR + en) with platform scope over DEV data, 0 JS errors.

Findings the tabs now show (and that need decisions):
- Online RAGAS judging is OFF (`AI_AUDIT_RAGAS_ENABLED=false`) and no judge model is pinned (`ai.eval.judge-provider`/
  `judge-model`): PROD has 0 judged turns, and on DEV the generator grades itself. Pinning the judge to the other family
  (codex) and turning sampling on is the cheapest real quality signal.
- Test mode is public (v1.95.3) — shown as a HIGH risk on the security tab.
- `chat_message` and `visitor_chat_log` have no retention purge; the per-session token cap does not cover the profile chat.
- DEV only: lexical (BM25) stage p50 ~20 s over the E2E-polluted corpus; PROD p50 30 ms.

## Jev — turning it on later
1. Create the TypeSafe account and key.
2. Env file next to each compose (Edit tool, never sed): `INTERVIEWME_JEV_ENABLED=true`, `INTERVIEWME_JEV_API_KEY=<key>`
   (optional `INTERVIEWME_JEV_BASE_URL`, `_MODEL`, `_TIMEOUT_MS`, `_BLOCK_THRESHOLD`), recreate the app — DEV first.
3. Validate the request/response shape against the real API (client marked `[não verificado]`:
   `ai-chat/.../guard/jev/JevGuardClient.java`), then use the test-mode checkboxes "Jev guard" / "Jev enforce".
4. Verdicts land in `rag_audit.trace.guard.jev` and on the security tab; compare with the Spec 052 harness and the
   Spec 055 benchmark before any enforcement on the visitor path.
