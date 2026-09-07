# ADR-002: Public API + OAuth2 architecture

**Status:** Accepted
**Date:** 2026-05-02
**Supersedes:** —
**Superseded by:** —
**Author:** Architecture (CodingOps)
**Related:** ADR-001 (multi-tenancy), `specs/015-public-apis-oauth2/spec.md`

---

## Context

InterviewMe shipped Waves 0-10 as a closed two-sided marketplace. PROD is at v1.39.0. Authentication today is first-party only: `JwtAuthenticationFilter` in `backend/src/main/java/com/interviewme/security/JwtAuthenticationFilter.java`, wired in `sboot/src/main/java/com/interviewme/config/SecurityConfig.java`, issues HS256 JWTs from `/api/auth/login`. Every authenticated path is one of:

- `/api/v1/**` — first-party SPA endpoints (frontend in `frontend/`)
- `/api/admin/**` — platform admin (ROLE_ADMIN)
- `/api/internal/test/**` — test backdoors
- `/api/public/**` — open endpoints (already used for public profile pages)

There is no notion of:
- Third-party clients (no `client_id` / `client_secret` registry).
- Scopes (the JWT carries roles only).
- Token introspection (tokens are opaque to the rest of the system).
- Rate limiting per-token (only HTTP-level limits).
- Audit of API calls (only `LlmRequestAudit` for LLM calls).

We need to ship public APIs (Wave 21-22) that companies' ATS systems can integrate against, and that a future MCP server (Wave 23) can sit on top of. This requires:

1. A way to register third-party clients and issue tokens to them.
2. A scope vocabulary so a token bound to a Greenhouse integration can only do `jobs:write` and not `companies:admin`.
3. A way to keep the multi-tenant gate intact when the principal is a `client_credentials` token (no user) instead of a user JWT.
4. A way to enforce that the existing `/api/v1/**` surface stays first-party-only and that third-party tokens cannot reach it.
5. URI versioning that ATS vendors (Greenhouse, Lever, Workday, Gupy) expect.

The hard constraint from `AGENTS.md` is the **multi-tenant defense-in-depth gate**: every authenticated controller path must enforce both the role/authority AND an explicit `tenantId` check in the service layer. This MUST hold for OAuth2 tokens too — the design has to make that ergonomic, not bolted on.

---

## Decision

### 1. OAuth2 server: **Spring Authorization Server (in-app, in `sboot` module)**

We adopt [Spring Authorization Server](https://docs.spring.io/spring-authorization-server/reference/) hosted in the existing `sboot` module. JWK is RSA-2048, private key in env (`OAUTH2_JWK_PRIVATE_KEY`), public key in env (`OAUTH2_JWK_PUBLIC_KEY`), rotated quarterly via a key-rollover bean that publishes the previous key's `kid` in `/.well-known/jwks.json` for the overlap window.

### 2. Flows: **`client_credentials`** + **`authorization_code` + PKCE** + **`device_code`**

- `client_credentials` for B2B server-to-server (ATS integrations).
- `authorization_code + PKCE` for user-delegated (MCP, CLIs, third-party apps).
- `device_code` for headless (CI, SSH-only servers).

Explicitly rejected: `password` grant (deprecated by OAuth2 BCP), `implicit` (superseded by PKCE).

### 3. Scope model: **per-resource granular, `<resource>:<action>` format**

Catalog: `profile:read`, `profile:write`, `jobs:read`, `jobs:write`, `applications:read`, `applications:write`, `candidates:search`, `candidates:read`, `companies:admin`, `audit:read`. Action vocabulary fixed: `read | write | search | admin`. Full mapping in `spec.md`.

Enforcement is **two-layer** (locked):
- Layer 1: `@PreAuthorize("hasAuthority('SCOPE_xxx')")` on the controller.
- Layer 2: explicit `resource.tenantId == token.getClaim("tenant_id")` check in the service, throws `AccessDeniedException` on mismatch.

Both layers required on every write endpoint. Same pattern as `LeadsService.updateStatus` and `RecruiterContactService.contactCandidate`.

### 4. URL namespace: **`/api/public/v1/**`**

URI-based versioning (`/v1`, `/v2`). Server-side enforced via two separate `SecurityFilterChain` beans:
- Order(1): public API chain — OAuth2 resource server (JWT decoder).
- Order(2): existing first-party chain — `JwtAuthenticationFilter`.

The chains do not share filters. Third-party tokens cannot reach `/api/v1/**`. First-party JWTs cannot reach `/api/public/v1/**` (different issuer, different signing key, different decoder).

### 5. Multi-tenant claim: **`tenant_id` is immutable per token**

For `client_credentials`: tenant comes from the registered client's `tenant_id` column.
For `authorization_code` / `device_code`: tenant comes from the user's currently active tenant at consent time.

To switch tenant, the client must obtain a new token. This is enforced by `OAuth2TokenCustomizer<JwtEncodingContext>` reading from our existing `User` and `RegisteredClient` repos.

### 6. Rate limiting: **bucket4j in-memory MVP, Redis when needed**

Three concurrent buckets per request: per-token, per-tenant, per-IP. In-memory `bucket4j` for Wave 21. Migrate to `bucket4j-redis` only when sustained load requires it (>50 RPS per tenant). Limits documented in `spec.md`.

### 7. Audit: **new `oauth2_audit_log` table extending the `LlmRequestAudit` pattern**

Every write call, every PII read, every 4xx/5xx, plus 1% sampling of read lists. 13-month retention with daily partitions.

### 8. OpenAPI 3.1: **springdoc-openapi v2.x**

Public spec at `/v3/api-docs`, Swagger UI at `/api-docs`, Postman collection auto-published in CI. Spectral lint as build gate.

---

## Alternatives considered

### Alternative A: Keycloak (sidecar, separate container)

**Pros:**
- Battle-tested, large security team patches CVEs aggressively.
- Built-in admin console (no need to build `/admin/api-clients` UI ourselves).
- Federated SSO out of the box (SAML, OIDC IdP brokering) — useful for Wave 25+ enterprise SSO.
- Realm-per-tenant model is *conceptually* clean for multi-tenancy.

**Cons (decisive):**
- **Multi-tenant claim mapping is painful.** Two options, both bad:
  - One realm per tenant: explodes operationally past ~50 tenants. Each realm has its own admin user, theme, key, login URL. We'd need orchestration just to provision/tear-down realms.
  - One realm with `tenant_id` as user attribute: requires a sync job from our `User` table → Keycloak users via the Admin REST API. Two sources of truth, drift risk, sync lag.
- **Second deploy unit.** Adds a Keycloak container to `docker-compose.yml`, a separate Postgres schema (or its own DB), separate upgrade cycles, separate alerting.
- **Login UX divergence.** User clicks "Login" → bounces to Keycloak's themed page → bounces back. Feasible but adds a redirect we don't want for first-party SPA users.
- **Operational ownership.** Keycloak realm config is its own DSL (export/import JSON). Drift between dev/prod is a known pain point in shops that run it.
- **Scope mapping for `client_credentials`** still requires us to write a custom mapper to inject `tenant_id` per client.

### Alternative B: Roll our own OAuth2 server

**Pros:**
- Total control.
- No dependency surface.

**Cons (decisive):**
- Writing an OAuth2 authorization server from scratch is a year of work to get right. Token introspection, refresh token rotation, PKCE verification, JWK rotation, authorization code single-use enforcement, replay protection — every one of these has known footguns.
- Spring Authorization Server is maintained by the Spring Security team (the same team that wrote the rest of our auth stack). It is the lowest-risk way to ship OAuth2 in a Spring Boot 3.x app today. Hard pass on rolling our own.

### Alternative C: Auth0 / Okta (managed SaaS)

**Pros:**
- Zero ops.
- Compliance certifications baked in (SOC 2, HIPAA).

**Cons (decisive):**
- **Cost.** $240/mo entry tier explodes once we hit 10k MAU. We have a credits-based pricing model we can't pass on at this margin.
- **Vendor lock-in** for the most security-critical component of the stack.
- **Multi-tenant claim** still requires custom rules on their side.
- **Latency.** Every API call adds a round-trip to Auth0 for token introspection (or we cache JWKs and accept staleness on revocation).
- **Compliance position.** EU customers asking "where do my auth secrets live" — managed-SaaS answer is harder than "in our own Postgres".

### Scope vocabulary alternatives

**Alternative: Resource-only scopes** (`jobs`, `applications`) with HTTP method authority implicit.
- Rejected: too coarse. A token granted `jobs` to read job listings can also delete them. Not acceptable.

**Alternative: Hierarchical scopes** (`jobs.read`, `jobs.write`, `jobs.write.create`).
- Rejected: over-engineering for v1. We can add `jobs:write:create` later as a non-breaking change if a customer asks. YAGNI today.

### Versioning alternatives

**Alternative: Header versioning** (`Accept: application/vnd.interviewme.v1+json`).
- Rejected: footgun in proxy/CDN chains, hard to grep in logs, requires SDK clients to set it correctly. URI versioning is what the integration market expects.

**Alternative: No version in v1, lock the contract forever.**
- Rejected: we will need v2 the moment we have to break a candidate-search response shape (likely within 18 months as ranking models evolve). Better to pay the URI-prefix cost upfront.

---

## Consequences

### Positive

- **One auth substrate for all third-party access.** ATS integrations, MCP, CLIs, future SDKs all use the same OAuth2 endpoints. New integration types are configuration, not new code.
- **Multi-tenant gate stays the same shape.** Service-layer `tenantId` check is identical whether the principal is a user JWT or an OAuth2 token — the source of truth (`token.tenant_id` claim) is just read differently.
- **Existing first-party surface untouched.** `JwtAuthenticationFilter` keeps working. SPA users notice nothing. Filter-chain isolation makes this safe.
- **Auditable from day one.** `oauth2_audit_log` is a hard requirement of compliance (LGPD in BR, GDPR in EU) for any third-party data access. Cheaper to build it now than retrofit.
- **MCP server (Wave 23) becomes trivial.** It is just an OAuth2 client. No custom auth code in the MCP repo. PKCE handles the "user logs in once on the device" UX cleanly.

### Negative / Risks

- **We own OAuth2 bugs.** Spring Authorization Server is maintained, but any custom code (claim customizer, registered-client repo, consent page) is our security perimeter. Mitigation: pin Spring Authorization Server version, subscribe to Spring Security advisories, add the public chain to the threat model in the next security review.
- **JWK rotation is a new operational surface.** We need a key-rollover process. Mitigation: bake it into Wave 21 (~2 days of work), automate quarterly via cron in the app.
- **Two filter chains is more config to reason about.** Mitigation: add an integration test (`PublicApiSurfaceTest`) that asserts the filter chain ordering hasn't drifted — fail the build if `/api/v1/**` is reachable with an OAuth2 token or `/api/public/v1/**` is reachable with a first-party JWT.
- **In-memory rate-limit doesn't survive restart.** Tokens get a fresh bucket on app boot. Mitigation: documented limitation; not exploitable beyond a 1-minute burst window since limits are per-minute-and-day combined and the day bucket lives in DB. When we move to Redis (Wave 24+), this becomes consistent across replicas.
- **Spring Authorization Server is a younger project than Keycloak.** It hit 1.0 GA in Nov 2022. Mitigation: stick to documented APIs, avoid unreleased features, contribute back any bugs we find.
- **`searchable_by_recruiters` becomes a hard prerequisite.** Wave 21 cannot ship `candidates:search` without it. Mitigation: pull the flag forward from Wave 4 backlog; ~3 days of work (column + UI toggle + migration).

### Neutral

- We do not adopt SSO federation in this ADR. When that need lands, we have two paths: (a) extend Spring Authorization Server with `OAuth2LoginConfigurer` for upstream IdPs (works for OIDC providers like Google, Microsoft); (b) revisit Keycloak if SAML is required. Decision deferred to that ADR.

---

## Implementation checklist (Wave 21)

- [ ] Add `spring-boot-starter-oauth2-authorization-server` and `spring-boot-starter-oauth2-resource-server` to `sboot/build.gradle.kts`.
- [ ] Add `springdoc-openapi-starter-webmvc-ui` to `sboot/build.gradle.kts`.
- [ ] Add `bucket4j-core` to `sboot/build.gradle.kts`.
- [ ] Liquibase migration: `oauth2_registered_client`, `oauth2_authorization`, `oauth2_authorization_consent`, `oauth2_audit_log`, `api_rate_limit_bucket` (timestamp-named, in `sboot/src/main/resources/db/changelog/`).
- [ ] `OAuth2AuthServerConfig.java` in `sboot/src/main/java/com/interviewme/config/`.
- [ ] Refactor `SecurityConfig.java` into two `SecurityFilterChain` beans with explicit `@Order`.
- [ ] `OAuth2TokenCustomizer` for `tenant_id`, `user_id`, `client_id` claims.
- [ ] `RegisteredClientRepository` JPA impl.
- [ ] `OAuth2AuthorizationService` JPA impl.
- [ ] `RateLimitFilter` registered on the public chain.
- [ ] `Oauth2AuditFilter` writing to `oauth2_audit_log`.
- [ ] `/admin/api-clients` UI (React, MUI, i18n in `oauth2.json` namespace).
- [ ] `/oauth2/consent` themed page.
- [ ] JWK rotation bean + cron.
- [ ] `PublicApiTenantIsolationTest` integration test.
- [ ] `PublicApiSurfaceTest` integration test (filter-chain isolation).
- [ ] springdoc OpenAPI grouped configuration (public spec only).
- [ ] Spectral lint in CI.
- [ ] E2E in `interview-me-test-prj`: `/oauth2/token` client_credentials, read endpoints, cross-tenant 403 assertion.
- [ ] Bump version in `gradle.properties` and `frontend/package.json`.
- [ ] Liquibase rollback tested on a fresh DEV DB.

---

## References

- `specs/015-public-apis-oauth2/spec.md` — full feature spec.
- `specs/015-public-apis-oauth2/mcp-vision.md` — Wave 23 forward-looking design.
- `AGENTS.md` — multi-tenant defense-in-depth contract (this is the contract this ADR has to honor).
- RFC 6749, RFC 7636, RFC 8628, RFC 7807, RFC 8594.
- OAuth 2.0 Security Best Current Practice (draft-ietf-oauth-security-topics).
- Spring Authorization Server reference (verify version against current Spring Boot at implementation time).
