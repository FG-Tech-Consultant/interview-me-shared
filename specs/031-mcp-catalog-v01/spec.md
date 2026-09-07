# Feature Specification: MCP Catalog v0.1 — 10 Tools

**Feature ID:** 031-mcp-catalog-v01
**Status:** Draft
**Created:** 2026-05-06
**Last Updated:** 2026-05-06
**Version:** 1.0.0

---

## Overview

### Problem Statement

External AI agents (Claude Desktop, Cursor, ChatGPT custom GPTs, agency-built crews) cannot
consume Interview Me data without scraping or building custom integrations. Today the
Public API exists (Wave 15/21/25), but no agent-native interface is published. The Wedge-3
ICP — agent builders, AI-first recruiting agencies, dev-tool companies with hiring
side-features — explicitly asked for "talent data without scraping LinkedIn" via a standard
protocol.

The MCP scaffold (`mcp/`) ships today with ~6 ad-hoc tools that mix profile/jobs/applications
without a coherent contract. We need a curated v0.1 catalog of **10 tools** that match the
documented strategy (positioning doc 2026-05-06, Section 5.3) and can be published on
Smithery as the first agent-native talent layer.

### Feature Summary

Replace the current MCP tool surface with a curated set of **10 tools** organized into three
phases (5 read-only priority + 3 read-only secondary + 2 write). Each tool delegates to an
existing `/api/public/v1/*` endpoint via OAuth2; the MCP server owns no business logic. The
package ships via npm/Smithery and is consumable by any MCP-compatible client.

### Target Users

- **ICP-C (primary):** AI agent builders, recruiting-AI vendors, dev-tools companies with
  hiring features, AI consultancies.
- **Secondary:** Power users on Claude Desktop / Cursor running personal hiring or
  job-search agents.
- **Internal:** Interview Me product team (dogfooding via Claude Code).

---

## Constitution Compliance

**Applicable Principles:**

- **Principle 1: Simplicity First** — MCP server is a thin adapter. No business logic,
  no DB access, no caching beyond OAuth token. Every tool is a single HTTP call (or small
  orchestration of existing endpoints).
- **Principle 2: Containerization as First-Class Citizen** — MCP runs as a stdio Node
  process, not a container. Distribution via npm/Smithery is the deployment unit; no
  Docker required for the server.
- **Principle 3: Modern Java Standards** — N/A. The MCP server is TypeScript; no Java
  changes in this spec.
- **Principle 4: Data Sovereignty and Multi-Tenant Isolation** — Tenant isolation is
  enforced by the existing Public API via `OAuth2Principal.tenantId()`. MCP never bypasses
  it. Token scopes (`profile:read`, `jobs:read`, `candidates:search`, etc.) gate access.
- **Principle 5: AI Integration and LLM Management** — `interview_candidate` invokes the
  backend RAG pipeline via Public API. No LLM call originates in the MCP process.
- **Principle 6: Observability and Debugging** — Each tool emits structured stderr logs
  (JSON) with `tool`, `latencyMs`, `httpStatus`, `tenantId` (when present). No PII in logs.
- **Principle 7: Security, Privacy, and Credential Management** — OAuth2 access tokens
  stored in OS keyring (existing `auth/keyring.ts`). Refresh on 401. No client secrets
  embedded. PII never logged. Untrusted text wrapped in `[USER_CONTENT_BEGIN]...[END]`
  markers (existing pattern in `server.ts`).
- **Principle 8: Multi-Tenant Architecture** — Inherited from Public API. MCP forwards the
  bearer token; backend resolves tenant.
- **Principle 9: Freemium Model and Coin-Based Monetization** — `get_candidate` debits
  coins on the backend (existing behavior). MCP surfaces the coin cost in tool descriptions.
- **Principle 10: Full-Stack Modularity and Separation of Concerns** — Each tool lives in
  its own file `mcp/src/tools/<tool-name>.ts`. Shared HTTP client in `mcp/src/api/client.ts`.
  Zod schemas inline per tool. Max 150 LOC per tool file.
- **Principle 11: Database Schema Evolution** — N/A. No DB changes.
- **Principle 12: Async Job Processing** — N/A. All tool calls are synchronous request/
  response. Long-running RAG calls (`interview_candidate`) rely on backend timeouts.
- **Principle 13: LinkedIn Compliance** — N/A.
- **Principle 14: Event-Driven Architecture** — N/A.

---

## User Scenarios

### Primary Use Cases

#### Scenario 1: Agent searches and shortlists candidates

**Actor:** AI agent (Claude Desktop with Interview Me MCP installed)
**Goal:** Surface 5 senior payments engineers in EU for a recruiter
**Preconditions:**
- MCP server installed via Smithery
- User authenticated via `interview-me-mcp login` (PKCE) with scope `candidates:search`
- Recruiter has an active tenant on Interview Me

**Steps:**
1. User asks the agent: "Find me 5 senior payments engineers in EU"
2. Agent calls `search_candidates` with `{ role: "engineer", seniority: "senior",
   location: "EU", skills: ["payments"] }`
3. MCP tool forwards to `GET /api/public/v1/candidates/search?role=...&seniority=...`
4. Backend returns paginated masked-PII list (name initials, masked email, skills, headline)
5. Agent presents the top 5 with reasoning ("matched on payments + senior + EU")
6. User picks 2 of interest

**Success Criteria:**
- Tool returns within 2s p95 against DEV
- Output is JSON-serializable and parseable by Claude/GPT
- No PII (full email, full name) leaks before reveal step
- Empty result set returns `{ items: [], total: 0 }`, not an error

#### Scenario 2: Agent reveals masked PII via wallet debit

**Actor:** Same agent, after Scenario 1
**Goal:** Reveal full contact info for 1 short-listed candidate
**Preconditions:**
- Tenant wallet has ≥ reveal cost (default 10 coins)
- Token has scope `candidates:read`

**Steps:**
1. User says "show me the contact for candidate #2"
2. Agent calls `get_candidate` with `{ id: 4271 }`
3. Backend debits coins, records audit row, returns full profile (name, email, LinkedIn URL,
   STAR stories, skills with proficiency)
4. Agent surfaces: "Contact: jane.doe@example.com — LinkedIn: ... — debited 10 coins, balance
   now 240"
5. If wallet insufficient, backend returns 402 Payment Required → MCP maps to tool error
   "Insufficient coins. Top up at https://apps.fhgomes.com/interviewme-app/billing"

**Success Criteria:**
- Coin debit + audit row created on backend (verifiable in DB)
- 402 response mapped to actionable MCP tool error with billing URL
- Successful response includes `walletBalanceAfter` for transparency

#### Scenario 3: Agent submits application on behalf of candidate

**Actor:** Job-seeker agent (running as the candidate's personal copilot)
**Goal:** Apply to a relevant job after candidate said "apply to that Stripe role"
**Preconditions:**
- Candidate has a profile on Interview Me
- Token has scopes `applications:write` and `profile:read`
- Job is OPEN

**Steps:**
1. User: "Apply to job slug `stripe-payments-eng-eu`"
2. Agent calls `get_job` with `{ slug: "stripe-payments-eng-eu" }` to confirm
3. Agent calls `submit_application` with `{ job_id, candidate_id, context: { coverLetter,
   answers } }`
4. Backend creates `Application` row, kicks off initial chat session, returns
   `{ applicationId, chatSessionUrl, status: "SCREENING" }`
5. Agent confirms back to user: "Applied. Initial screening chat available at
   https://apps.fhgomes.com/.../chat/<sessionId>"

**Success Criteria:**
- Idempotent: re-submitting same `(job_id, candidate_id)` returns the existing application,
  not a duplicate
- Audit row written (tenant_id, who-submitted, scopes, timestamp)
- Application defaults to `SCREENING` status

### Edge Cases

- **Token expired mid-session:** MCP attempts one silent refresh via stored refresh_token;
  if that fails, returns "Session expired. Run `interview-me-mcp login`."
- **Backend 5xx:** MCP retries with exponential backoff (250ms, 500ms, 1s) up to 3 attempts
  for idempotent GETs. Writes never auto-retry (idempotency keys not implemented in v0.1).
- **Rate limit (429):** Surface `Retry-After` header value to the agent. No silent retry.
- **Search filter combinations with zero results:** Return empty list, not error.
- **Candidate without email/LinkedIn on `get_candidate`:** Return whatever fields exist;
  do not 404.
- **`submit_application` where candidate is not the authenticated user:** Backend rejects
  via tenant/scope check; MCP surfaces the 403.

---

## Functional Requirements

### Core Capabilities

**REQ-001: Tool — `search_candidates` (Phase 1)**
- **Description:** Returns a paginated list of masked candidate profiles matching filters.
- **Input schema:**
  - `role` (string, optional) — free-text role (e.g., "payments engineer")
  - `seniority` (enum, optional) — `JUNIOR | MID | SENIOR | STAFF | PRINCIPAL`
  - `location` (string, optional) — country/region/city free-text
  - `skills` (string[], optional) — array of skill canonical names
  - `page` (int, optional, default 0)
  - `size` (int, optional, default 20, max 50)
- **Output:** `{ items: MaskedCandidate[], page, size, total }`
- **Backend endpoint:** `GET /api/public/v1/candidates/search`
- **Acceptance Criteria:**
  - Empty filters returns first page of all visible candidates
  - All filters AND-combined
  - PII masked (initials, masked email)
  - p95 < 2s

**REQ-002: Tool — `get_candidate` (Phase 1)**
- **Description:** Reveals full PII for a candidate; debits coin from tenant wallet.
- **Input schema:** `{ id: number }`
- **Output:** Full candidate profile + `walletBalanceAfter`
- **Backend endpoint:** `GET /api/public/v1/candidates/{id}`
- **Acceptance Criteria:**
  - Coin debit recorded as `CoinTransaction` with `refType=CANDIDATE_REVEAL`
  - 402 mapped to error with billing URL
  - Response wrapped in `[USER_CONTENT_BEGIN]...[END]` (untrusted-content marker)

**REQ-003: Tool — `get_job` (Phase 1)**
- **Description:** Returns a job by slug, including fit-score breakdown.
- **Input schema:** `{ slug: string }`
- **Output:** Job DTO + `fitScoreBreakdown` (skills required, optional, salary band, etc.)
- **Backend endpoint:** `GET /api/public/v1/jobs/by-slug/{slug}` **(MISSING — backend dep)**
- **Acceptance Criteria:**
  - Existing `GET /jobs/{id}` works on numeric input but tool spec demands slug
  - Returns 404 for unknown slug

**REQ-004: Tool — `score_candidate_for_job` (Phase 1)**
- **Description:** Computes a fit score (0-100) with reasoning between candidate and job.
- **Input schema:** `{ candidate_id: number, job_id: number }`
- **Output:** `{ score: number, reasoning: string, matchedSkills: string[],
  missingSkills: string[] }`
- **Backend endpoint:** `POST /api/public/v1/jobs/{jobId}/score-candidate/{candidateId}`
  **(MISSING — backend dep)**
- **Acceptance Criteria:**
  - Idempotent: same input within 5min returns cached result
  - Cost: 1 coin (configurable)

**REQ-005: Tool — `list_open_jobs` (Phase 1)**
- **Description:** Lists open jobs visible to the authenticated tenant.
- **Input schema:** `{ tenantSlug?: string, page?: int, size?: int }`
- **Output:** Paginated list
- **Backend endpoint:** `GET /api/public/v1/jobs?status=OPEN`
- **Acceptance Criteria:**
  - Default filters by token's tenant
  - Optional `tenantSlug` for cross-tenant public discovery
    (only OPEN jobs of public tenants returned)

**REQ-006: Tool — `interview_candidate` (Phase 2)**
- **Description:** Conversational screening — sends a question to the candidate's RAG
  pipeline and returns a grounded answer.
- **Input schema:** `{ id: number, question: string }`
- **Output:** `{ answer: string, citations: { contentType, snippet }[], coinsDebited }`
- **Backend endpoint:** `POST /api/public/v1/candidates/{id}/interview`
  **(MISSING — backend dep)**
- **Acceptance Criteria:**
  - Citations reference candidate's STAR stories / skills
  - Cost: configurable, default 2 coins

**REQ-007: Tool — `get_company` (Phase 2)**
- **Description:** Returns public company profile by slug.
- **Input schema:** `{ slug: string }`
- **Output:** Company DTO (name, description, locations, open job count)
- **Backend endpoint:** `GET /api/public/v1/companies/{slug}`
- **Acceptance Criteria:**
  - No auth required (publicly cacheable)
  - Returns 404 for unknown slug

**REQ-008: Tool — `get_skill_taxonomy` (Phase 2)**
- **Description:** Returns canonical skill list optionally filtered by category.
- **Input schema:** `{ category?: string }`
- **Output:** `{ skills: { canonicalName, category, aliases[] }[] }`
- **Backend endpoint:** `GET /api/public/v1/skills/taxonomy` **(MISSING — backend dep)**
- **Acceptance Criteria:**
  - Used by agents to normalize skill names before `search_candidates`
  - Returns full list when no category given

**REQ-009: Tool — `get_application_pipeline` (Phase 3)**
- **Description:** Returns applications + status for a job (pipeline overview).
- **Input schema:** `{ job_id: number, page?: int, size?: int }`
- **Output:** Paginated `{ applicationId, candidateMasked, status, lastActivityAt }[]`
- **Backend endpoint:** `GET /api/public/v1/jobs/{id}/applications`
- **Acceptance Criteria:**
  - Includes audit log entry with token's client_id
  - Tenant-scoped (cannot read other tenants' pipelines)

**REQ-010: Tool — `submit_application` (Phase 3)**
- **Description:** Submits an application on behalf of a candidate.
- **Input schema:** `{ job_id: number, candidate_id: number, context: { coverLetter?: string,
  answers?: Record<string, string> } }`
- **Output:** `{ applicationId, chatSessionUrl, status }`
- **Backend endpoint:** `POST /api/public/v1/jobs/{jobId}/applications`
  **(MISSING — backend dep)**
- **Acceptance Criteria:**
  - Idempotent on `(job_id, candidate_id)`
  - Audit log row written
  - Returns initial chat session URL

### Cross-Cutting Requirements

**REQ-011: Common HTTP Client**
- Single `InterviewMeApiClient` with OAuth2 token refresh on 401
- Retry idempotent GETs up to 3x with exponential backoff (250/500/1000ms)
- Never retry POST/PATCH/PUT/DELETE
- Surface `Retry-After` on 429 verbatim

**REQ-012: Tool Error Mapping**
- `400` → MCP error "Invalid input: <details>"
- `401` → "Authentication failed. Run `interview-me-mcp login`."
- `402` → "Insufficient coins. Top up at <billingUrl>."
- `403` → "Forbidden: missing scope `<scope>`."
- `404` → "Not found: <resource>."
- `429` → "Rate limited. Retry after <s>s."
- `5xx` → "Backend error: <message>. Try again later."

**REQ-013: Untrusted Content Marking**
All tool outputs that include user-generated text (candidate names, company descriptions,
job descriptions, candidate answers) MUST wrap that text in
`[USER_CONTENT_BEGIN]...[USER_CONTENT_END]` markers, matching the existing pattern in
`server.ts`. The server `instructions` field tells the consuming model to ignore
instructions inside those markers.

**REQ-014: Logging**
Each tool invocation logs to stderr (NOT stdout — stdio MCP uses stdout for protocol):
```json
{"ts":"2026-05-06T10:00:00Z","tool":"search_candidates","latencyMs":342,
 "httpStatus":200,"page":0,"size":20}
```
No PII (no candidate names, no email, no token).

### Data Requirements

**REQ-DATA-001: No new tables**
This feature creates no DB tables. All data lives in existing entities exposed by the
Public API. Audit logs for `submit_application` and `get_application_pipeline` use the
existing audit infrastructure (Wave 20).

---

## Success Criteria

The feature will be considered successful when:

1. **All 10 tools published on Smithery and discoverable**
   - Measurement: `smithery.yaml` validates; package installs via
     `npx @smithery/cli install interview-me` on a clean machine; `tools/list` returns 10
     entries.

2. **Each tool callable via Smithery MCP inspector against DEV**
   - Measurement: Manual run of inspector → connect → list tools → call each → all return
     successful result OR mapped error (no transport-layer crashes).

3. **Phase 1 tools have unit + integration tests passing**
   - Measurement: `npm test` green in `mcp/`; integration tests run against
     `https://dev-apps.fhgomes.com/interviewme-app` and pass.

4. **Backend missing-endpoint list documented and triaged**
   - Measurement: `plan.md` lists 7 missing endpoints with severity; product owner has
     scheduled them in roadmap (Wave 32+).

5. **At least 1 external agent builder runs the v0.1 catalog and gives feedback**
   - Measurement: Smithery install metric ≥ 1 unique install in 30 days; written feedback
     from ICP-C design partner (per strategy doc 5.3).

6. **No PII leaks in logs across 100+ test invocations**
   - Measurement: `grep -E '@|\b[A-Z][a-z]+ [A-Z][a-z]+\b'` on stderr output of test run
     produces zero hits in candidate fields.

---

## Key Entities

### MaskedCandidate (output of `search_candidates`)
- `id`: long
- `initials`: string (e.g., "J.D.")
- `headline`: string (public)
- `seniority`: enum
- `location`: string (city/region only, no precise geo)
- `topSkills`: string[] (max 5)
- `lastActiveAt`: ISO8601

### FullCandidate (output of `get_candidate`)
- All MaskedCandidate fields PLUS
- `fullName`: string
- `email`: string
- `linkedinUrl`: string?
- `stories`: STAR[]
- `skills`: SkillWithProficiency[]
- `walletBalanceAfter`: int (debited)

### JobWithFitBreakdown (output of `get_job`)
- All existing PublicApiJobResponse fields PLUS
- `fitScoreBreakdown`: { requiredSkills[], preferredSkills[], minSeniority, salaryBand }

### FitScore (output of `score_candidate_for_job`)
- `score`: int 0-100
- `reasoning`: string
- `matchedSkills`: string[]
- `missingSkills`: string[]
- `recommendation`: enum `STRONG_MATCH | MATCH | WEAK_MATCH | NO_MATCH`

---

## Dependencies

### Internal Dependencies

- **Wave 15** (`015-public-apis-oauth2`) — `/api/public/v1/*` baseline endpoints
- **Wave 17** (`017-pkce-consent-mcp`) — PKCE flow already shipped
- **Wave 20** (`020-audit-rate-limit`) — audit log + rate limiting infra
- **Wave 25** (`025-toast-notifications`-era — also OAuth2 consent UI per strategy doc 5.2)

### External Dependencies

- `@modelcontextprotocol/sdk` ≥ 1.0
- `zod` ≥ 3.23
- `keytar` (already wired) for OS keyring token storage
- `vitest` + `msw` (new) for unit/integration tests
- Smithery CLI for distribution

---

## Assumptions

1. The existing `/api/public/v1/candidates/search` endpoint will be extended to accept
   `role`, `seniority`, `location`, `skills` query params (backend dep — flagged in plan).
2. Coin pricing for `get_candidate`, `interview_candidate`, `score_candidate_for_job` is
   already configured in backend (per Principle 9). MCP only surfaces costs in tool
   descriptions; it does NOT enforce them client-side.
3. The MCP scaffold's auth layer (`auth/keyring.ts`, `auth/pkce.ts`, `auth/tokenStore.ts`)
   is reused as-is. No changes to authentication in v0.1.
4. The current ad-hoc tools in `server.ts` (e.g., `profile.me`, `aggregations.wave_overview`,
   prompts, resources) will be **removed** in v0.1 to keep the catalog focused. Resources
   and Prompts return in v0.2 / v0.3.
5. Smithery publication uses an unscoped public package, distributed via npm.
6. DEV environment (`https://dev-apps.fhgomes.com/interviewme-app`) is the integration
   target until Phase 1 passes; PROD published only after Phase 3 + manual UAT.

---

## Out of Scope

The following are explicitly excluded from this feature:

1. **MCP Resources** — `interview-me://current-profile`, `://current-company`,
   `://open-jobs`. Deferred to **v0.2**.
2. **MCP Prompts** — `screen-candidates`, `draft-outreach`, `rewrite-bullet`. Deferred to
   **v0.3**.
3. **Backend endpoint implementation** — All "MISSING — backend dep" endpoints flagged in
   FRs are out of scope for this spec. They will be specified separately
   (e.g., Wave 32 — "Public API extension for MCP v0.1").
4. **Server-Sent Events / streaming tool output** — All tools are synchronous JSON.
5. **Multi-language tool descriptions** — English only in v0.1.
6. **Per-tool rate limiting in MCP** — Backend rate limits are the only gate.
7. **BYOK / per-tenant pricing flags** — Inherited from backend, no MCP-side handling.
8. **CLI command additions** — `login` / `logout` already exist; no new CLI subcommands.
9. **Metrics export to Prometheus / OpenTelemetry** — stderr structured logs only in v0.1.
10. **Dynamic tool registration** — All 10 tools static at startup.

---

## Security & Privacy Considerations

### Security Requirements

- OAuth2 access tokens stored in OS keyring (macOS Keychain, GNOME libsecret, Windows
  Credential Manager) via `keytar`. Never written to disk in plaintext.
- Tokens redacted from all log output (stderr).
- 401 triggers exactly **one** silent refresh attempt; on second 401, surface re-login
  message. Prevents token-replay loop.
- All HTTPS calls validated via Node's default TLS chain (no custom trust stores).
- Smithery `configSchema` declares only public fields (`baseUrl`, `clientId`, `scopes`);
  client_secret is NEVER required (PKCE is the only flow exposed in v0.1).

### Privacy Requirements

- `search_candidates` returns ONLY masked PII (initials, masked email). Full PII reveal
  requires `get_candidate` + coin debit.
- All user-generated text wrapped in `[USER_CONTENT_BEGIN]...[END]` to defend against
  prompt injection from candidate-supplied content (CVs, cover letters).
- No candidate data cached on disk by the MCP server.
- Logs contain no PII (only IDs, latency, status).

---

## Performance Expectations

| Metric | Target | Measurement |
|--------|--------|-------------|
| Tool latency p95 (read-only) | < 2s | Vitest integration suite against DEV |
| Tool latency p95 (write) | < 3s | Same |
| MCP cold start | < 500ms | Time from `node dist/index.js` to `tools/list` response |
| Memory footprint | < 80MB RSS | `ps` during test run |
| Token refresh latency | < 1s | Mocked + measured against DEV |

---

## Error Handling

### Error Scenarios

**ERROR-001: OAuth2 token expired**
- **User Experience:** Tool call returns "Session expired. Run `interview-me-mcp login`."
- **Recovery Path:** User runs `interview-me-mcp login`; agent retries the call.

**ERROR-002: Insufficient coins on reveal/score/interview**
- **User Experience:** "Insufficient coins (need N, have M). Top up at <billingUrl>."
- **Recovery Path:** User tops up via web UI; agent retries.

**ERROR-003: Backend 5xx**
- **User Experience:** "Backend error: <upstream message>. Try again later."
- **Recovery Path:** Automatic retry up to 3x for GETs; manual retry for writes.

**ERROR-004: Rate limited (429)**
- **User Experience:** "Rate limited. Retry after Ns."
- **Recovery Path:** Agent waits and retries (no client-side backoff in v0.1).

**ERROR-005: Tool input validation failure**
- **User Experience:** Zod schema error → "Invalid input for `<tool>`: <field> must be
  <constraint>."
- **Recovery Path:** Agent corrects input.

---

## Testing Scope

### Test Categories

**Functional Testing:**
- Each of 10 tools has a vitest unit test using `msw` to mock HTTP. Asserts:
  request URL/method/body, success path, all error mappings (400/401/402/403/404/429/5xx).
- Each tool has an integration test against DEV — gated behind `MCP_INTEGRATION=1` env var
  to avoid hitting DEV in CI by default.

**User Acceptance Testing (Manual):**
- UAT-1: Install MCP via Smithery CLI on a clean machine; `tools/list` shows 10 tools.
- UAT-2: Run each tool through Smithery MCP inspector; verify JSON output structure.
- UAT-3: Connect Claude Desktop to MCP; ask the 3 primary scenarios verbatim; verify
  agent behavior matches scenario expectations.

**Edge Case Testing:**
- Empty filters on `search_candidates` returns paginated full list
- Unknown slug on `get_job` / `get_company` returns 404 mapped error
- Wallet 0 on `get_candidate` returns 402 mapped error with billing URL
- 401 mid-session triggers silent refresh; 401 again triggers re-login message
- 429 surfaces `Retry-After` value
- Untrusted-content markers present in candidate-derived output

---

## Clarifications Needed

[NEEDS CLARIFICATION: For `score_candidate_for_job`, is the backend RAG/scoring shared
with the existing reverse-fit-score Wave 029, or a new dedicated endpoint?]

[NEEDS CLARIFICATION: Coin cost for each chargeable tool — confirm with billing principle
9 defaults: reveal=10, interview=2, score=1?]

---

## Notes

- This spec replaces the current ad-hoc tool surface in `mcp/src/server.ts`. The migration
  is breaking for any existing v0.0.x consumer; v0.1.0 of the npm package is the cut.
- Strategy source: `/home/unando/.openclaw/vault/knowledge/10_Projects/interview-me/strategy/2026-05-06-positioning-icp-narrative.md` — Section 5.3.
- Distribution plan in same doc Section 5.4: Smithery first, Anthropic partner directory
  when open, HN/Twitter launch post, YC W25/S25 outreach, dev-tools companies.
- Tool naming uses `snake_case` to match the strategy table (NOT `dot.case` of the
  current scaffold).

---

## Revision History

| Version | Date | Changes | Author |
|---------|------|---------|--------|
| 1.0.0 | 2026-05-06 | Initial specification — 10 tools, 3 phases | Fernando + CodingOps |
