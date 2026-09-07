# Feature Specification: Public APIs with OAuth2

**Feature ID:** 015
**Status:** Accepted (6 open Qs resolved 2026-05-02)
**Created:** 2026-05-02
**Last Updated:** 2026-05-02
**Version:** 1.0.0
**Target waves:** Wave 21 (read APIs) → Wave 22 (write APIs) → Wave 23 (MCP v0.1)

---

## Overview

### Problem Statement

InterviewMe is now a two-sided marketplace (Wave 0-10): professionals own profiles, companies post jobs, recruiters reach out, applications flow through pipelines. The next strategic unlock is **programmatic access** so that:

1. Companies plug their existing **ATS / HRIS** (Greenhouse, Lever, Workday, Gupy, Kenoby, Solides) into InterviewMe — push job openings, pull applications, sync candidate status changes back to the ATS.
2. Recruiters and developers can build **custom integrations** (Slack bots, Sheets exports, Zapier-style automations).
3. A future **MCP server** (separate repo, see `mcp-vision.md`) lets LLMs (Claude Desktop, Claude Code, ChatGPT, n8n) talk to InterviewMe natively. The MCP is just *another OAuth2 client* — the public API is the substrate, not coupled to the MCP.

Today, every authenticated path goes through the in-house `JwtAuthenticationFilter` (`backend/src/main/java/com/interviewme/security/JwtAuthenticationFilter.java`) wired in `SecurityConfig.java`. JWTs are first-party only (issued by `/api/auth/login` and `/api/auth/register`) and there is **no scope model, no third-party client registration, no token introspection, no rate limiting** beyond the implicit one-token-per-session. We need an OAuth2 layer that does not break the existing first-party JWT auth, that respects the multi-tenant defense-in-depth gate from `AGENTS.md`, and that we can ship in three controlled waves.

### Feature Summary

Add an **OAuth2 Authorization Server** alongside the existing JWT auth. Add a new URL namespace `/api/public/v1/**` that authenticates via Bearer access token (JWT, RS256) carrying a `scope` claim and a `tenant_id` claim. Existing first-party `/api/v1/**` paths stay on `JwtAuthenticationFilter` and are *not* exposed to third-party clients. Versioned with URI prefix (`/v1`). Documented via OpenAPI 3.1 (springdoc-openapi). Rate-limited per token + tenant + IP (bucket4j in-memory MVP, Redis-backed when we hit the second tenant doing >50 RPS sustained). Every write call lands in an audit table extending the `LlmRequestAudit` pattern.

### Target Users

- **Company admins / engineering teams** integrating their ATS or building custom dashboards.
- **Recruiters** automating candidate sourcing through their preferred tooling.
- **Individual professionals** wanting to manage their profile via CLI, MCP, or scripts.
- **Future LLM agents** (Claude, ChatGPT, custom) consuming the API through the MCP server (Wave 23).

### Non-goals (v1)

- **No GraphQL.** REST + OpenAPI covers the integration surface that ATS vendors expect; GraphQL would double our schema maintenance.
- **No gRPC.** Same reason; not what the integration market expects in HR-tech.
- **No SCIM 2.0 user provisioning.** We have one User model, not enterprise SSO/IdP. Revisit when we land our first 5k-seat customer.
- **No SSO from external IdPs (Okta, Azure AD).** Different feature ("Login with your ATS"). Out of scope.
- **No webhooks in v1** (listed below as a Wave 24 candidate).
- **No public POST `/applications`** — applying is a UX flow with chat / fit scoring / credits side effects. Will be revisited once the marketplace pricing lands.

---

## Constitution Compliance

- **Principle 1 (Simplicity First):** One auth server (Spring Authorization Server, in-process), one URL namespace (`/api/public/v1/**`), one scope vocabulary. No second deploy unit.
- **Principle: Multi-tenancy defense in depth (AGENTS.md):** Every public endpoint that touches a tenant resource enforces BOTH `@PreAuthorize("hasAuthority('SCOPE_xyz')")` AND an explicit `resource.tenantId == token.tenantId` check in the service. Cross-tenant calls 403. The token's `tenant_id` claim is the only source of truth — never trust query/path parameters for tenant scoping.
- **Principle: Migrations contract:** New tables (`oauth2_registered_client`, `oauth2_authorization`, `oauth2_authorization_consent`, `oauth2_audit_log`, `api_rate_limit_bucket`) ship as new timestamp-named Liquibase changesets in `sboot/src/main/resources/db/changelog/`, never edit deployed migrations.
- **Principle: AI cost tracking:** Public API calls that route through LLM (e.g. `candidates/search` with semantic ranking, `get_candidate_fit_score`) MUST emit a `LlmRequestAudit` row tagged with the OAuth2 client_id so we can bill or rate-limit AI usage per integration.
- **Principle: `@Transactional` boundary:** Same rule. Public controllers do not catch mapped exceptions inside `@Transactional`. Service layer owns the transaction.

---

## OAuth2 Flows

We support three flows. Each maps to a class of integration.

### 1. `client_credentials` — server-to-server / B2B

**Use case:** A company's ATS posting jobs and pulling applications. No human in the loop. Long-lived integration.

**Why:** It's the OAuth2 flow ATS vendors expect. No browser, no redirect URIs. Credentials live in the ATS's secret store.

**How it works in our model:**
- A `COMPANY_ADMIN` registers an OAuth2 client through `/admin/api-clients` (UI added in Wave 21).
- Server returns `client_id` + `client_secret` (shown once, hashed at rest with BCrypt).
- The client is bound to ONE tenant (the company that registered it). Token includes `tenant_id` claim for that tenant only.
- Scopes are picked from the registration UI, capped by what `COMPANY_ADMIN` is allowed to grant (e.g. cannot grant `companies:admin` from a tenant-scoped client).
- Access token TTL: **1h**. No refresh token (just re-issue with credentials).

### 2. `authorization_code` + PKCE — user-delegated

**Use case:** MCP server (Claude Desktop / Claude Code / ChatGPT), a CLI like `interview-me login`, a third-party web app that wants to act as a user.

**Why:** PKCE is the modern replacement for implicit. No client secret needed for public clients (CLIs, mobile, MCP). The user explicitly consents at `/oauth2/consent` to the requested scopes.

**How it works:**
- Public client (no secret) is pre-registered with a redirect URI list (e.g. `http://127.0.0.1:*/callback` for CLIs/MCP, or `https://...` for hosted).
- User browser opens `/oauth2/authorize?response_type=code&client_id=...&scope=...&code_challenge=...&code_challenge_method=S256`.
- After login (existing form login or session reuse), user lands on `/oauth2/consent` showing the scopes the client is asking for, scoped to the user's current tenant.
- Authorization code (60s TTL) exchanged at `/oauth2/token` with the PKCE verifier.
- Access token TTL: **1h**, refresh token TTL: **30d, rotating**.
- Token's `tenant_id` claim = user's currently active tenant at consent time.

### 3. `urn:ietf:params:oauth:grant-type:device_code` — headless devices / dev CLIs

**Use case:** SSH-only servers, dev containers, scripts on a CI box where no browser is available locally.

**Why:** Lets us ship `interview-me login` that prints `Visit https://apps.fhgomes.com/interviewme-app/device and enter code ABCD-1234` — works in any context. Optional flow, but cheap to enable once we have Spring Authorization Server.

**Behavior:** Standard RFC 8628. Device polls `/oauth2/token` every `interval` seconds until user completes consent in browser. Same scope/tenant rules as authorization_code.

### Flows we are NOT supporting

- **`password` grant (Resource Owner Password Credentials):** deprecated by OAuth2 BCP. Forces third parties to handle plaintext credentials. Hard no.
- **`implicit`:** superseded by `authorization_code + PKCE`. Hard no.
- **JWT Bearer (`urn:ietf:params:oauth:grant-type:jwt-bearer`) for IdP federation:** out of scope until Wave 25+ (SSO).

---

## Scopes Design

Scopes are **per-resource, granular, action-suffixed**. Format: `<resource>:<action>`. Action vocabulary is fixed: `read | write | search | admin`.

### Catalog (v1)

| Scope | Grants | Granted by |
|---|---|---|
| `profile:read` | Read the authenticated user's own profile, experiences, skills, stories | Any authenticated user (delegated flow) |
| `profile:write` | Mutate the authenticated user's own profile | Any authenticated user |
| `jobs:read` | List/get jobs owned by the token's tenant | `COMPANY_ADMIN` of that tenant |
| `jobs:write` | Create/update/close jobs in the token's tenant | `COMPANY_ADMIN` |
| `applications:read` | List applications for jobs in the token's tenant | `COMPANY_ADMIN`, `RECRUITER` |
| `applications:write` | Move application status (e.g. screen → interview → hired/rejected) | `COMPANY_ADMIN`, `RECRUITER` |
| `candidates:search` | Search the global candidate pool (respects each candidate's `searchable_by_recruiters` flag) | `COMPANY_ADMIN`, `RECRUITER` |
| `candidates:read` | Fetch a specific candidate's public profile + a recruiter-allowed projection | Same; rate-limited stricter |
| `companies:admin` | Register a new company programmatically (POST `/companies`), update company metadata | Platform `ADMIN` only |
| `audit:read` | Read the tenant's own OAuth2 audit log | `COMPANY_ADMIN` |

### Endpoint → scope mapping

| Endpoint | Scopes required |
|---|---|
| `GET /api/public/v1/companies/{slug}` | (none — public) |
| `GET /api/public/v1/jobs?companyId=&status=&page=` | `jobs:read` |
| `GET /api/public/v1/jobs/{id}` | `jobs:read` |
| `POST /api/public/v1/jobs` | `jobs:write` |
| `PATCH /api/public/v1/jobs/{id}` | `jobs:write` |
| `DELETE /api/public/v1/jobs/{id}` | `jobs:write` |
| `GET /api/public/v1/jobs/{id}/applications` | `applications:read` |
| `PATCH /api/public/v1/applications/{id}/status` | `applications:write` |
| `GET /api/public/v1/candidates/search?skills=&seniority=` | `candidates:search` |
| `GET /api/public/v1/candidates/{id}` | `candidates:read` |
| `POST /api/public/v1/companies` | `companies:admin` |
| `GET /api/public/v1/profile/me` | `profile:read` |
| `PUT /api/public/v1/profile/me` | `profile:write` |
| `GET /api/public/v1/audit?from=&to=` | `audit:read` |

### Enforcement pattern (locked)

Every controller method on `/api/public/v1/**`:

```java
@PreAuthorize("hasAuthority('SCOPE_jobs:write')")
@PostMapping("/jobs")
public ResponseEntity<JobResponse> createJob(@RequestBody @Valid CreateJobRequest req,
                                             @AuthenticationPrincipal Jwt token) {
    // Service enforces: req.companyId belongs to token.tenant_id
    return ResponseEntity.status(201).body(jobsApiService.create(req, token));
}
```

Service layer:

```java
@Transactional
public JobResponse create(CreateJobRequest req, Jwt token) {
    Long tokenTenant = token.getClaim("tenant_id");
    Company company = companyRepository.findById(req.companyId())
        .orElseThrow(() -> new EntityNotFoundException("company"));
    if (!company.getTenantId().equals(tokenTenant)) {
        throw new AccessDeniedException("cross-tenant write blocked");
    }
    // ...
}
```

This is the same defense-in-depth pattern locked in `LeadsService.updateStatus` and `RecruiterContactService.contactCandidate`. The scope check (Spring auth) is necessary but not sufficient — the tenant claim check is the actual gate. **Both must be present on every write endpoint.**

---

## Multi-tenant Gate

### Token claims (RS256 JWT)

```json
{
  "iss": "https://apps.fhgomes.com/interviewme-app",
  "sub": "user:8421" | "client:greenhouse-prod-x",
  "aud": ["api"],
  "client_id": "greenhouse-prod-x",
  "tenant_id": 17,
  "user_id": 8421,
  "scope": "jobs:read jobs:write applications:read",
  "iat": 1746190000,
  "exp": 1746193600,
  "jti": "..."
}
```

- For `client_credentials`: `sub` = `client:<client_id>`, `user_id` absent, `tenant_id` = client's bound tenant.
- For `authorization_code`/`device_code`: `sub` = `user:<id>`, `user_id` = same, `tenant_id` = user's active tenant at consent time.
- `tenant_id` is **immutable per token**. To switch tenant, get a new token.

### `JwtAuthenticationConverter`

Spring Security's `JwtAuthenticationConverter` extracts `scope` and prefixes each with `SCOPE_` for `@PreAuthorize`. Tenant claim is read directly via `Jwt#getClaim("tenant_id")` in service code.

### SecurityConfig change

`SecurityConfig.java` (current) wires a single `SecurityFilterChain`. We split into TWO chains by URL matcher:

```java
@Bean
@Order(1)
SecurityFilterChain publicApiChain(HttpSecurity http) throws Exception {
    http
        .securityMatcher("/api/public/v1/**", "/oauth2/**", "/.well-known/**")
        .authorizeHttpRequests(a -> a
            .requestMatchers("/api/public/v1/companies/*").permitAll()
            .requestMatchers("/oauth2/**", "/.well-known/**").permitAll()
            .anyRequest().authenticated())
        .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(scopeConverter())))
        .sessionManagement(s -> s.sessionCreationPolicy(STATELESS));
    return http.build();
}

@Bean
@Order(2)
SecurityFilterChain firstPartyChain(HttpSecurity http) throws Exception {
    // EXISTING chain from SecurityConfig.java — JwtAuthenticationFilter wired here
    // /api/auth/**, /api/v1/**, /api/admin/**, /api/internal/**, /api/public/**
}
```

The two filter chains do **not** share filters. `JwtAuthenticationFilter` (first-party) never runs on `/api/public/v1/**`. The OAuth2 resource server filter never runs on `/api/v1/**`. This isolation is what makes it safe to ship third-party tokens without risking the existing surface.

### Cross-tenant test contract

Wave 21 ships an integration test class `PublicApiTenantIsolationTest` that, for every endpoint in the catalog, tries to read/write a resource that belongs to **tenant B** using a token issued for **tenant A**. Expected: **403 on every single endpoint**. CI fails the build if any 200/404 leak appears.

---

## Token Issuance — Decision: Spring Authorization Server (in-app)

**Picked: Spring Authorization Server 1.x** (Apache 2.0, hosted in `sboot` module).

Full ADR in `adr-002-public-api-oauth2.md`. Short version:

| | Spring Authorization Server (in-app) | Keycloak (sidecar) |
|---|---|---|
| Language fit | Spring Boot, same JVM | Java, but separate WildFly/Quarkus runtime |
| Multi-tenant model | We control the schema, trivially add `tenant_id` claim from our own User table | Realm-per-tenant or attribute-mapper hack — both painful |
| Ops burden | Zero (one container) | Second container, second DB schema, separate upgrades |
| User UX | Existing login form, no redirect surprise | Different login page, must theme |
| Code surface | ~6 new config classes | ~0 server code, ~500 LOC client config |
| Cost | None | Keycloak itself is free, but ops time is real |
| Risk | We own auth bugs | We inherit Keycloak CVE patching (also positive: their security team is bigger) |

**Why we pick in-app:** the multi-tenant claim mapping is the deciding factor. Our `tenant_id` lives in our `User` and `Company` tables. With Spring Authorization Server we write a `OAuth2TokenCustomizer` that reads from our existing repos. With Keycloak we'd have to either run one realm per tenant (operational nightmare past 50 tenants) or push every tenant_id into Keycloak's user-attribute store and keep them in sync via a webhook (yet another sync to maintain). Given we already own Spring Security, adding the authorization server is incremental complexity we can audit ourselves.

**When we'd revisit:** if we land federated SSO requirements from a 5k-seat enterprise customer, Keycloak buys us realm federation, identity brokering, SAML — features we don't need today.

### What ships in `sboot/`

- `OAuth2AuthServerConfig.java` — `@EnableAuthorizationServer`-equivalent bean wiring (Spring Authorization Server uses `OAuth2AuthorizationServerConfigurer`).
- `RegisteredClientRepository` JPA implementation against `oauth2_registered_client` table.
- `OAuth2AuthorizationService` JPA impl against `oauth2_authorization` table.
- `JwkSource` backed by RSA keypair from env (`OAUTH2_JWK_PRIVATE_KEY`, `OAUTH2_JWK_PUBLIC_KEY` — generated once, rotated quarterly).
- `OAuth2TokenCustomizer<JwtEncodingContext>` that injects `tenant_id`, `user_id`, `client_id` claims.

### What ships in `frontend/`

- `/admin/api-clients` UI for `COMPANY_ADMIN` to create/list/revoke API clients.
- `/oauth2/consent` page (replaces Spring's default) themed in MUI, i18n in `frontend/src/locales/{en,pt-BR}/oauth2.json`.

---

## API Surface — Minimum Lovable v1

All paths under `/api/public/v1/`. JSON request/response. RFC 7807 problem-details for errors.

### Public (no auth)

- `GET /companies/{slug}` — public company profile (already exists at `/p/c/{slug}`; this is the API-shaped twin). Returns: name, description, logo, public job count.

### `jobs:read`

- `GET /jobs?companyId=&status=&page=&size=` — paginated list. `status ∈ {DRAFT, OPEN, CLOSED}`. Tenant filter is implicit from token.
- `GET /jobs/{id}` — single job detail.

### `jobs:write`

- `POST /jobs` — create. Body: `{ companyId, title, description, requirements[], location, remote, seniority, salary?: { min, max, currency } }`. Server enforces `companyId.tenantId == token.tenant_id`.
- `PATCH /jobs/{id}` — partial update. Same tenant gate.
- `DELETE /jobs/{id}` — soft-delete (status → CLOSED, archived_at = now).

### `applications:read`

- `GET /jobs/{id}/applications?status=&page=` — list applications for a job. Same tenant gate on the parent job.

### `applications:write`

- `PATCH /applications/{id}/status` — body `{ status: "SCREENING" | "INTERVIEW" | "OFFER" | "HIRED" | "REJECTED", note?: string }`. Triggers existing status-change side effects (notification to candidate, audit row).

### `candidates:search`

- `GET /candidates/search?skills=python,kafka&seniority=SENIOR&location=remote&page=&size=`. **Respects `users.searchable_by_recruiters` flag (Wave 4 backlog item, ships in this wave as a hard prerequisite — see Risks).** Returns masked candidates: `{ id, headline, skills, seniority, locationCountry, matchScore }`. PII (name, email, photo) revealed only via `candidates:read` on a specific id, and that reveal counts as a contact event in the existing wallet system (credits debited).

### `candidates:read`

- `GET /candidates/{id}` — full public projection of candidate. PII revealed → wallet debited via existing `RecruiterContactService.contactCandidate` reuse path.

### `companies:admin` (platform ADMIN only)

- `POST /companies` — body `{ name, slug, ownerEmail, plan }`. Creates a tenant and bootstraps a `COMPANY_ADMIN` user with an invite link. Used for partner onboarding flows.

### `profile:read` / `profile:write`

- `GET /profile/me` — authenticated user's full profile (experiences, education, skills, stories).
- `PUT /profile/me` — replace top-level profile (headline, summary, location, contact preferences). Sub-resources (experiences, skills) ship in Wave 22 with their own paths: `POST /profile/me/experiences`, etc.

### Pagination contract

Every list endpoint:
- Query: `page` (0-indexed), `size` (default 20, max 100).
- Response wrapper: `{ "items": [...], "page": 0, "size": 20, "totalElements": 137, "totalPages": 7 }`.
- Hard cap: 100 items per page. Larger requests → 400 with problem-details.

### Error contract (RFC 7807)

```json
{
  "type": "https://apps.fhgomes.com/interviewme-app/problems/insufficient-scope",
  "title": "Insufficient scope",
  "status": 403,
  "detail": "Token has scopes [jobs:read] but endpoint requires jobs:write",
  "instance": "/api/public/v1/jobs/482"
}
```

---

## Rate Limiting

### Buckets (three layers, all enforced)

1. **Per token (`jti`):** sliding window. Free tier: 60 req/min, 5k req/day. Paid tier: 600 req/min, 100k req/day.
2. **Per tenant (`tenant_id`):** sum of all tokens' usage. Free tier: 200 req/min, 20k req/day. Paid: 2000 req/min, 500k req/day.
3. **Per IP (origin):** 300 req/min regardless of token. Anti-abuse for shared infrastructure.

When any bucket is exhausted → **429 Too Many Requests** with:
- `Retry-After: <seconds>` header (RFC 6585)
- `X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-RateLimit-Reset` headers (de-facto standard, helps client libs)
- RFC 7807 body: `{ "type": ".../problems/rate-limit-exceeded", "title": "Rate limit exceeded", "status": 429, "detail": "Token bucket exhausted; retry in 14s", "scope": "token" }`.

### Implementation

- **MVP (Wave 21):** [bucket4j](https://github.com/bucket4j/bucket4j) with in-memory backend. Configured in `sboot/src/main/java/com/interviewme/security/RateLimitFilter.java`, registered in the publicApiChain after the JWT filter.
- **Scale (Wave 24+):** when we land second tenant doing >50 RPS sustained, swap in-memory for `bucket4j-redis` against the existing Redis cache (already in compose for session storage). Same code, different `ProxyManager`. No API change.

### Special endpoints

- `candidates:search` is more expensive (semantic search hits pgvector + LLM). Costs **5 tokens per call** instead of 1. Documented in OpenAPI.
- `candidates:read` reveal triggers a wallet debit; not rate-limited beyond the global token bucket because the wallet itself is a budget.

---

## Versioning — Decision: URI-based (`/v1`)

Picked URI: `/api/public/v1/...`.

**Why URI over header:**
- ATS vendors and SDK generators (OpenAPI Generator, Postman) handle URI versioning trivially. Header versioning (`Accept: application/vnd.interviewme.v1+json`) requires every client to set headers correctly and is a known footgun in CDN/proxy chains (some intermediaries strip custom Accept variants).
- URI versioning is grep-able in logs (`/v1/jobs` vs `/v2/jobs`) — operational gold during a v1→v2 migration.
- The cost (uglier URLs) is irrelevant for an integration API.

**Deprecation contract:** when v2 ships, v1 stays online for **12 months minimum** with `Sunset: <date>` and `Deprecation: true` headers per RFC 8594. Breaking changes only happen across major versions. Additive changes (new optional fields, new endpoints) ship in v1 without a version bump.

---

## OpenAPI 3.1

- **Generator:** [springdoc-openapi-starter-webmvc-ui](https://springdoc.org/) v2.x (compatible with Spring Boot 3.x and Spring Authorization Server).
- **Spec endpoint:** `GET /v3/api-docs` (JSON), `GET /v3/api-docs.yaml` (YAML).
- **Swagger UI:** `GET /api-docs` (we override the default `/swagger-ui` to match our subpath convention).
- **Filtering:** `GroupedOpenApi` configured to expose only `/api/public/v1/**` paths in the public spec. The internal `/api/v1/**` surface gets its own private spec at `/v3/api-docs/internal` accessible only to `ROLE_ADMIN`.
- **Postman collection:** generated from the OpenAPI spec via `openapi-to-postmanv2` in CI, published to `https://apps.fhgomes.com/interviewme-app/api-docs/postman.json`. Linked from the public spec landing page.
- **SDK generation (Wave 22+):** OpenAPI Generator produces TS, Python, Java SDKs published to npm (`@fhgomes/interview-me-sdk`), PyPI, Maven Central. Not in v1 scope, but the spec must be SDK-generation-clean (every operation has `operationId`, every schema has `$ref` not inline, every error has documented status codes).

### OpenAPI quality gate (CI)

- Spectral lint with the `spectral:oas` ruleset → fail build on warnings.
- Custom rule: every `POST/PATCH/PUT/DELETE` operation MUST list a `security` requirement with at least one scope.
- Custom rule: every operation MUST document `429` and `403` responses.

---

## Audit Log

Extend the existing `LlmRequestAudit` pattern (see `backend/src/main/java/com/interviewme/audit/...`) into a new table `oauth2_audit_log`:

```
id BIGSERIAL PK
ts TIMESTAMPTZ NOT NULL
client_id VARCHAR(64) NOT NULL          -- OAuth2 client id
user_id BIGINT                          -- null for client_credentials
tenant_id BIGINT NOT NULL
http_method VARCHAR(8) NOT NULL
path VARCHAR(512) NOT NULL
status_code INT NOT NULL
scope_used VARCHAR(64)                  -- which scope authorized this call
request_id UUID NOT NULL                -- correlation id, also returned in X-Request-Id header
ip_addr INET NOT NULL
user_agent VARCHAR(256)
duration_ms INT NOT NULL
error_code VARCHAR(64)                  -- problem-details type when status >= 400
```

**What lands in the audit:**
- Every write call (POST/PATCH/PUT/DELETE) — always.
- Every read call that returns PII (`candidates:read`, `applications:read`) — always.
- Every 4xx/5xx — always (helps debug integration partners).
- Plain `jobs:read` paginated list calls — sampled at 1/100 to keep volume sane.

**Retention:** 13 months (covers annual audit cycles + 1 month grace). Daily partition. Older partitions dropped via cron.

**Access:** `audit:read` scope exposes `GET /api/public/v1/audit?from=&to=` to a tenant for its own client_ids only. Platform `ADMIN` reads via the internal `/api/admin/audit` UI.

---

## Webhooks (post-MVP, Wave 24 candidate)

Out of scope for v1 implementation, but documented here so the data model in Wave 21 doesn't paint us into a corner.

### Obvious target events

- `application.created` — new application landed on a tenant's job. Most-requested by ATS integrators (their pull-vs-push debate dies the moment they get this).
- `application.status_changed` — tenant moved candidate through the pipeline (closes the loop with their CRM).
- `job.published` — useful for "post to LinkedIn / Slack / job board" automations.
- `job.closed` — same automations, reverse direction.
- `candidate.matched` — when our matching engine flags a high-fit candidate against an open job (Wave 7+).
- `recruiter.contacted_candidate` — useful for compliance tooling (tracking outreach in regulated industries).

### Signature contract (when we ship)

- HMAC-SHA256 with per-subscription secret in `X-InterviewMe-Signature: t=<unix>,v1=<hex>` header (Stripe-style).
- Replay window: 5 minutes (`t` must be within ±300s of receiver's clock).
- At-least-once delivery, exponential backoff (1m → 5m → 30m → 2h → 12h → drop), receiver expected to be idempotent on `event_id`.

---

## Implementation phasing

### Wave 21 (read-only foundation)

- Spring Authorization Server wired in `sboot/`, JWK keypair in env, RegisteredClientRepository on Postgres.
- New SecurityConfig with two filter chains (no behavior change to existing `/api/v1/**`).
- Liquibase migrations for `oauth2_*` tables + `oauth2_audit_log` + `api_rate_limit_bucket`.
- `OAuth2TokenCustomizer` injecting `tenant_id`, `user_id`, `client_id`.
- `/admin/api-clients` UI for client CRUD (COMPANY_ADMIN-scoped).
- `/oauth2/consent` MUI page with i18n.
- Endpoints shipped: all `*:read`, `*:search`, the public `GET /companies/{slug}`. NO write endpoints yet.
- bucket4j in-memory rate limiting filter on the public chain.
- springdoc-openapi exposing public spec.
- `PublicApiTenantIsolationTest` integration test covering every read endpoint.
- E2E (`interview-me-test-prj`): smoke tests hitting `/oauth2/token` (client_credentials) and the read endpoints, asserting 403 on cross-tenant.

### Wave 22 (write APIs + SDKs)

- All `*:write` endpoints.
- `companies:admin` POST `/companies`.
- `applications:write` with side-effects re-using existing services.
- OpenAPI spec frozen → npm/PyPI SDKs published.
- Postman collection auto-published.
- Stripe-grade error responses across the board.

### Wave 23 (MCP server v0.1)

- New repo `interview-me-mcp-prj` (TypeScript).
- See `mcp-vision.md`.

### Wave 24 (candidates)

- Webhooks v1.
- bucket4j → Redis migration if RPS demands.
- `candidates:search` semantic ranking with LLM (cost-tracked via `LlmRequestAudit`).

---

## Resolved decisions (locked by Fernando 2026-05-02)

Spec promoted from Draft → **Accepted**. The 6 architect-recommended answers are all approved as-is:

1. **Rate limits — APPROVED:** 60 RPM free / 600 RPM paid as starting numbers. Instrument actuals for 4 weeks post-launch, then tune. Do NOT tie to credits wallet in v1.
2. **`searchable_by_recruiters` flag — APPROVED OPT-IN:** Default `false` for ALL users. Add a one-time UI prompt in existing settings flow during Wave 21. LGPD-safe; no backfill of existing accounts to `true`.
3. **MCP repo license — APPROVED MIT:** `interview-me-mcp-prj` ships MIT. Main `interview-me-prj` stays Apache 2.0 unchanged.
4. **JWK rotation — APPROVED AUTOMATIC QUARTERLY:** Key-rollover bean ships in Wave 21 with 14-day overlap window. ~2d extra dev cost; eliminates Risk R8.
5. **`POST /applications` — APPROVED DEFER TO WAVE 25:** Apply UX has chat + fit-score + credits side effects that aren't API-ergonomic in v1. Wave 21+22 ship read+write of jobs/applications/candidates/profile only.
6. **Migrate `/api/v1/**` to OAuth2 — APPROVED NEVER:** Two-chain split is permanent. SPA endpoints stay on first-party `JwtAuthenticationFilter`; OAuth2 only governs `/api/public/v1/**`.

**Next handoff:** dispatch `im-planner` with this spec to produce `plan.md`.

---

## References

- AGENTS.md (this repo) — multi-tenant defense in depth, soft-auth probe, transactional boundary.
- `.specify/memory/constitution.md` — 14 core principles.
- `sboot/src/main/java/com/interviewme/config/SecurityConfig.java` — current filter chain.
- `backend/src/main/java/com/interviewme/security/JwtAuthenticationFilter.java` — current first-party JWT filter.
- `backend/src/main/java/com/interviewme/service/LeadsService.java` — locked tenant-gate pattern.
- `backend/src/main/java/com/interviewme/service/RecruiterContactService.java` — locked PII-reveal pattern.
- RFC 6749 (OAuth 2.0), RFC 7636 (PKCE), RFC 8628 (Device Authorization), RFC 8693 (Token Exchange — future), RFC 7807 (Problem Details), RFC 8594 (Sunset header), RFC 6585 (429).
- OAuth 2.0 Security Best Current Practice (draft-ietf-oauth-security-topics-29).
- [Spring Authorization Server reference](https://docs.spring.io/spring-authorization-server/reference/) (verify exact version against current Spring Boot 3.x at implementation time via Context7).
- [bucket4j](https://github.com/bucket4j/bucket4j) v8.x.
- [springdoc-openapi](https://springdoc.org/) v2.x.
