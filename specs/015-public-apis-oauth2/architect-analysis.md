# Architect Analysis — Public APIs (OAuth2) + MCP Server

**Document type:** Architect's narrative analysis — strategic + technical + risk lens
**For:** Fernando — to read end-to-end before greenlighting Wave 21
**Companion artefacts (read in this order if you have time):**
1. This document — the "why and how" at a senior-architect altitude
2. `spec.md` — locked feature contract (508 lines)
3. `adr-002-public-api-oauth2.md` — locked technical decision
4. `mcp-vision.md` — Wave 23 forward design

**Status:** Architect's pass complete. Awaiting Fernando's decision on the **6 Open Questions** at the bottom of `spec.md` before dispatching `im-planner`.

---

## 1. The strategic frame — why now, why this shape

InterviewMe today (PROD v1.39.x) is a **closed two-sided marketplace**: Professionals own profiles, Companies post jobs, Recruiters reach out, Applications flow through pipelines. Waves 0–10 proved the marketplace mechanics work end-to-end with a real seed customer (Sigma).

The next strategic unlock is **programmatic access**. There are three distinct demands all pointing at the same architecture:

1. **Companies want to plug their existing ATS** (Greenhouse, Lever, Workday, Gupy, Solides, Kenoby) into InterviewMe rather than maintain two systems. Without an API, an ATS-anchored company cannot adopt us. This is a **deal-breaker** for any Series-B+ tech company we'd want as a logo.
2. **Recruiters and individual devs want automations** — Slack notifications when a high-fit candidate appears, a Sheets export of inbound leads, a Zapier hook that calls their CRM. Today they screenshot. They will not screenshot at scale.
3. **LLM-native integration is now table-stakes**. Claude Desktop, Claude Code, ChatGPT, Cursor, n8n, custom agents — they all speak [Model Context Protocol (MCP)](https://modelcontextprotocol.io). A recruiter asking Claude "find me three Java seniors in São Paulo who applied to my open roles last month" is a conversation that *should* hit our system natively, not via a screenshot.

The architect's reading: these are **not three projects, they are one substrate**. The public API is the substrate. The MCP server is one client on top of it. The future Zapier app is another. The ATS plug-in is another. **Build the substrate once, properly, and the rest are weeks not quarters.**

This is why the work is sequenced as **Wave 21 (read APIs + auth foundation) → Wave 22 (write APIs + SDKs) → Wave 23 (MCP server in a separate repo) → Wave 24 (webhooks)**. Each wave delivers user-visible value on its own and unblocks the next without retrofitting.

---

## 2. The single non-negotiable: multi-tenant defense in depth

`AGENTS.md` rule #1 is the **multi-tenant defense-in-depth gate**. Every protected controller path must enforce BOTH:

- An auth-layer check (`@PreAuthorize` on role/authority) AND
- An explicit `resource.tenantId == currentPrincipal.tenantId` check inside the service, throwing `AccessDeniedException` on mismatch.

This rule is what makes our marketplace safe to operate. **Any architectural choice that makes that rule less ergonomic is wrong.** It's the lens I used to evaluate every option in ADR-002.

For OAuth2 specifically this means:
- The token MUST carry an immutable `tenant_id` claim.
- The `tenant_id` claim is **the only source of truth** — never trust query/path parameters for tenant scoping.
- For `client_credentials`: tenant comes from the registered client's bound tenant column.
- For user-delegated flows (`authorization_code`, `device_code`): tenant comes from the user's currently active tenant *at consent time*; switching tenants requires a new token.
- Cross-tenant probes return 403 — there is an integration test (`PublicApiTenantIsolationTest`) that walks **every endpoint in the catalog with a wrong-tenant token and fails the build if any 200 leaks**.

This pattern is already locked in `LeadsService.updateStatus` and `RecruiterContactService.contactCandidate`. The OAuth2 work extends, not invents, this discipline.

---

## 3. The auth-server decision (ADR-002): Spring Authorization Server, in-process

I picked **Spring Authorization Server** in the existing `sboot` module rather than Keycloak as a sidecar. The full tradeoff matrix is in ADR-002 §"Alternatives considered". The deciding factor:

> **Multi-tenant claim mapping.** Our `tenant_id` lives in our `User` and `Company` tables. With Spring Authorization Server, an `OAuth2TokenCustomizer<JwtEncodingContext>` reads from existing repos in 30 lines. With Keycloak, we'd run one realm per tenant (operational nightmare past 50 tenants) or push every tenant_id into Keycloak's user-attribute store and keep them in sync via a webhook (yet another sync to maintain).

Secondary factors that pushed the same direction:
- **Ops:** zero new containers, zero new DB schemas. Keycloak adds a sidecar + its own DB + its own upgrade path + its own monitoring.
- **UX:** users hit our existing login page, not a themed Keycloak page. Lower cognitive load, fewer XSS surfaces.
- **Ownership:** we already own Spring Security in this codebase. Adding the auth-server config classes (≈6 files) is incremental complexity we can audit ourselves. Keycloak is "free until you hit a CVE on a Friday at 17:00".

**When I'd revisit this call:** if we land federated SSO requirements from a 5k-seat enterprise customer, Keycloak buys us SAML, OIDC IdP brokering, realm federation — features we don't need today. Reversal cost: 1 quarter of focused work to migrate, manageable. So the pick is "right for now, reversible if scale changes".

---

## 4. The chain isolation insight (the part I want to stress)

The most important **structural** decision in `spec.md` §"SecurityConfig change" is the **two-filter-chain split**:

```java
@Bean @Order(1)
SecurityFilterChain publicApiChain(HttpSecurity http) {
  http.securityMatcher("/api/public/v1/**", "/oauth2/**", "/.well-known/**")
      .oauth2ResourceServer(o -> o.jwt(...))
      .sessionManagement(s -> s.sessionCreationPolicy(STATELESS));
  // ...
}

@Bean @Order(2)
SecurityFilterChain firstPartyChain(HttpSecurity http) {
  // EXISTING chain — JwtAuthenticationFilter wired here
  // /api/auth/**, /api/v1/**, /api/admin/**, /api/internal/**, /api/public/**
}
```

**Why this matters:** the two chains do **not share filters**. `JwtAuthenticationFilter` (first-party) never runs on `/api/public/v1/**`. The OAuth2 resource server filter never runs on `/api/v1/**`. Different signing keys, different decoders, different issuer.

This isolation is what makes it **safe to ship third-party tokens without risking the existing surface**. A bug in the OAuth2 chain cannot grant access to the SPA endpoints. A leaked first-party JWT cannot call public APIs. The blast radius of either is contained to its own chain.

This pattern also locks the answer to Open Question 6: **we never migrate `/api/v1/**` to OAuth2.** The two surfaces have different threat models (browser-resident SPA token vs. server-resident integration token). Forcing the SPA through OAuth2 buys us nothing and adds latency on every page load.

---

## 5. Surface area — what ships, in what wave, why that order

### Wave 21 — Read foundation + OAuth2 server (estimate: ~3 weeks of one focused dev)

Rationale: **risk-first ordering**. The OAuth2 server, the JWK lifecycle, the rate-limit filter, the audit log — those are the pieces with the most "you will discover surprise" quotient. Ship them with read-only endpoints so a misconfiguration lands as a 403, not a corrupted job posting.

Endpoints shipped:
- `GET /api/public/v1/companies/{slug}` (no auth, public)
- All `*:read` endpoints (`jobs`, `applications`, `profile`, `audit`)
- `candidates:search`, `candidates:read` (with PII reveal → wallet debit reuse)

What ships besides endpoints:
- `OAuth2AuthorizationServerConfigurer` wiring in `sboot/`.
- `RegisteredClientRepository` JPA implementation against new `oauth2_registered_client` table.
- `OAuth2TokenCustomizer` injecting `tenant_id`, `user_id`, `client_id`.
- `/admin/api-clients` MUI page (`COMPANY_ADMIN`-scoped) for client CRUD.
- `/oauth2/consent` MUI-themed page replacing Spring's default (i18n in `oauth2.json`).
- `bucket4j` in-memory rate-limit filter on the public chain.
- `springdoc-openapi` exposing the public spec at `/v3/api-docs`.
- `PublicApiTenantIsolationTest` integration test covering every read endpoint cross-tenant.
- E2E in `interview-me-test-prj` — smoke for `/oauth2/token` (client_credentials) + each read endpoint + cross-tenant 403 assertion.

### Wave 22 — Write APIs + SDKs (estimate: ~2 weeks)

All `*:write` + `companies:admin` POST `/companies`. OpenAPI spec frozen. SDK generation kicked off — TypeScript (npm), Python (PyPI), Java (Maven Central). Postman collection auto-published in CI. RFC 7807 problem-details across the board.

Why second: writes ship after we've watched a week of read traffic and confirmed the auth model is behaving in PROD. The write path adds **mutating side effects** (status changes notify candidates, job creation may fan out to the matching engine) — bugs cost more.

### Wave 23 — MCP Server v0.1 (new repo `interview-me-mcp-prj`, estimate: ~2 weeks)

Separate repo, TypeScript, MIT license, distributed via npm and Smithery. Full design in `mcp-vision.md`. The MCP is **just another OAuth2 client** — it does not bypass the substrate, it consumes it. Tool catalog (v0.1) covers the read operations and the safest writes. PROD readiness hinges on: stdio + HTTP transports both clean, OS keyring auth, browser PKCE handoff working in Claude Desktop / Claude Code / ChatGPT.

### Wave 24 — Webhooks + cost optimizations (estimate: ~2 weeks)

`application.created`, `application.status_changed`, `job.published`, `job.closed`, `candidate.matched`. HMAC-SHA256 signature, Stripe-style replay window, exponential backoff. If by then any tenant is sustaining >50 RPS, swap `bucket4j` in-memory → `bucket4j-redis`.

---

## 6. The MCP server bet — why I think it pays off (and the sober counter)

### Why I'm bullish

The MCP ecosystem is doing now what REST APIs did in 2005 — it's becoming the way LLM hosts talk to vendor systems. An MCP server published to Smithery and npm is **discovery infrastructure**: any Claude Desktop user installing other MCPs will see ours in the listing. Zero ad spend. Distribution lives where the user already is.

For our ICP — Tech Leads, Architects, Recruiters who already use Claude Code or ChatGPT — having InterviewMe as an MCP means:

- A recruiter asks Claude "find me three Java seniors in São Paulo who applied to my open roles last month" and the LLM resolves it via our `candidates:search` + `applications:read` tools — no UI navigation.
- A dev runs `interview-me-mcp login` once and from then on, Claude Code can fetch their profile, draft a tailored CV bullet via our `rewrite-bullet` prompt, and push it back via `profile:write`.
- A company admin tells ChatGPT "post these three jobs from this PDF and put me at the top of the inbox if anyone with `kafka + go` applies" — and the LLM uses our `jobs:write` + (Wave 24) webhook subscription tools.

These are not far-future scenarios. The MCP TypeScript SDK ships these primitives today. The constraint is not the protocol; it's having a clean public API to wrap.

### The sober counter

- **MCP is moving fast.** Spec breaks every ~6 weeks as new transports/auth modes land. Maintenance is real.
- **Streamable HTTP transport with OAuth2 PKCE in the browser is fiddly.** First version may need 2 iterations to feel right in Claude.ai web vs ChatGPT.
- **LLM hosts are still buggy hosts.** Claude Desktop and ChatGPT both have rough edges around long-running tool calls (>30s). Our `candidates:search` semantic ranking will need to stream or chunk.
- **Discovery on Smithery is meaningful but not magic.** We will still need to write a launch post, demo video, and one good case study to crack the install-curve threshold.

The bet is positive-EV given the substrate is being built anyway. If the MCP underperforms, we still have a real public API + SDK, which is the table-stakes integration story regardless. **The MCP is a leveraged outcome on a fixed-cost substrate** — exactly the kind of bet I'd make.

---

## 7. Risks I want Fernando to feel before greenlighting

| # | Risk | Probability | Impact | Mitigation locked? |
|---|---|---|---|---|
| R1 | OAuth2 server config error allows cross-tenant token reuse | Low | Catastrophic | Yes — `PublicApiTenantIsolationTest` is the build gate; two-chain isolation; immutable claim |
| R2 | JWK private key leak | Low | Severe (token forgery) | Partial — env-var only, never on disk; quarterly rotation. **Open Q4 must be answered.** |
| R3 | Rate-limit too loose, single tenant DoSes the API | Medium | Medium | bucket4j on Wave 21; per-tenant + per-IP buckets; 429 headers |
| R4 | `searchable_by_recruiters` flag ships default-true and exposes profiles users didn't intend | Medium | High (LGPD + reputational) | **Open Q2 — strong recommendation: opt-in, not opt-out** |
| R5 | OpenAPI spec drifts from actual behavior, ATS integrators break in subtle ways | Medium | High (lost trust) | Spectral lint as build gate; SDKs generated from spec, not hand-written |
| R6 | MCP server CVE in `@modelcontextprotocol/sdk` requires emergency patch | Medium | Medium (npm hotfix) | Separate repo isolates blast radius; `dependabot` + monthly audit |
| R7 | We pick Spring Authorization Server now, then need federated SSO for an enterprise deal in 6 months | Low-Medium | Medium (1 quarter of migration work) | Acceptable; write the integration as `OAuth2ResourceServer` only — Keycloak slots in as token issuer without rewriting endpoints |
| R8 | Quarterly JWK rotation script forgotten, tokens stop validating | Low | High (entire API down 1h) | **Open Q4 — recommend automatic rotation with overlap window in Wave 21** |
| R9 | `candidates:search` LLM cost spirals when an integrator loops it | Medium | Medium ($) | Cost = 5x bucket per call; `LlmRequestAudit` per call tagged with `client_id`; per-tenant credit cap |
| R10 | MCP server `npx` install pattern flagged by some corp proxies | Low-Medium | Low (workaround: npm install global) | Document in MCP README; provide Docker image as fallback |

The mitigations are real, not theatrical. R1 and R4 are the two that would keep me up at night — both have explicit gates in the plan.

---

## 8. The 6 open questions Fernando must answer before `im-planner` dispatches

Repeated from `spec.md` for convenience, with my recommended answers:

1. **Free-tier vs paid-tier rate limits** — *My pick:* start with the numbers in spec (60 RPM free / 600 RPM paid), instrument actuals for 4 weeks, then tune from data. Don't tie to credits wallet in v1.
2. **`searchable_by_recruiters` flag default** — *My pick:* **opt-in**. Default `false`. Add a one-time UI prompt in the existing settings flow. Don't get into LGPD trouble for a Wave 4 backlog item we never finished.
3. **MCP repo license** — *My pick:* **MIT for `interview-me-mcp-prj`** (matches Smithery norm); main repo unchanged at Apache 2.0.
4. **JWK rotation cadence** — *My pick:* **automatic quarterly with 14-day overlap window**. ~2 days extra dev work in Wave 21, eliminates R8.
5. **`POST /applications` (apply via API)** — *My pick:* **defer to Wave 25**. The apply UX has chat + fit-score + credits side effects that are not API-ergonomic. Ship the read side, watch how integrators want to use it, then design the write side from real demand.
6. **Migrate `/api/v1/**` to OAuth2** — *My pick:* **never**. Different threat model. The two-chain split locks this in correctly.

If you accept these recommendations as-is, dispatch `im-planner` with `specs/015-public-apis-oauth2/spec.md`. If any one differs, write the override into `spec.md` first, then dispatch.

---

## 9. The MCP repo — what to commit to *now* (without writing it now)

`mcp-vision.md` lays out the full design. To keep Wave 23 dispatchable without re-architecting under pressure, lock these decisions **today** even though the repo doesn't exist yet:

- **Name:** `interview-me-mcp-prj` (repo) → `@fhgomes/interview-me-mcp` (npm).
- **Language:** TypeScript. (Python is a fine second; don't switch later.)
- **License:** MIT.
- **Transports:** stdio + Streamable HTTP, both shipped in v0.1.
- **Auth:** OAuth2 PKCE, OS keyring for stdio, in-memory bearer for HTTP. **No** API-key shortcut. Key shortcuts always become the prod attack surface.
- **Tool catalog v0.1:** profile.{me,update,bullet.rewrite}, jobs.{list,get}, applications.{list,update_status}, candidates.{search,reveal}, aggregations.{wave_overview}.
- **Distribution:** npm + Smithery. CI on tag → publish.
- **CI must run `npm test && npm run typecheck && npx @modelcontextprotocol/inspector test` in <60s.**

Locking these now means the MCP wave is "execute the plan" rather than "design + execute".

---

## 10. What to do with this document

- **You (Fernando):** read §1, §6, §7, §8. Make the 6 calls in §8. If you accept all 6, reply "GO Wave 21" and the next dispatch is `im-planner`.
- **`im-planner`:** uses this analysis + `spec.md` + `adr-002-public-api-oauth2.md` to write `specs/015-public-apis-oauth2/plan.md`.
- **`im-task-decomposer`:** uses `plan.md` to write `tasks.md`.
- **`im-implementer` (parallel batches):** executes Wave 21 tasks, deploys DEV, stops at PROD.
- **`im-qa`:** owns `PublicApiTenantIsolationTest` integration coverage + Playwright smoke for `/oauth2/token` + cross-tenant 403 assertions.
- **`im-reviewer`:** signs off Wave 21 against this analysis + `spec.md`/`plan.md`/`tasks.md`/`AGENTS.md`.

---

## Architect sign-off

The substrate is real, the wave sequence is sober, the auth model is the right call for our tenancy story, and the MCP is a leveraged outcome on a fixed-cost substrate. The risks I'd lose sleep over (R1, R4, R8) all have explicit mitigations in the plan. **Recommend GO**, conditional on Fernando answering the 6 open questions in §8.

— Architect (CodingOps, 2026-05-02)
