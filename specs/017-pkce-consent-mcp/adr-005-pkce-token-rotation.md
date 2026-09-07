# ADR-005: Extend the custom `OAuth2TokenController` for PKCE + refresh-rotation rather than migrate to Spring Authorization Server

**Spec:** `specs/017-pkce-consent-mcp/spec.md`
**Status:** Proposed
**Decision date:** 2026-05-06
**Deciders:** Architect agent + Fernando
**Related:**
- ADR-002 (`specs/015-public-apis-oauth2/adr-002-public-api-oauth2.md`) — original commitment to "Spring Authorization Server (in-app)" as the long-term shape.
- ADR-003 (`specs/015-public-apis-oauth2/adr-003-jwk-rotation.md`) — DB-persisted JWK with AES-256-GCM rotation; this ADR consumes that infrastructure unchanged.
- ADR-004 (`specs/016-byok-llm-provider/adr-004-byok-encryption.md`) — second domain reusing `KeyEnvelopeService`; precedent for "extend in place rather than migrate."
- `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md` Phase 3 ("Full Spring Authorization Server") and Phase 4 ("Authorization Code + PKCE + Consent UI") — this ADR explicitly chooses Phase 4 path WITHOUT Phase 3.

---

## Context

Wave 21 (`v1.40.0`) shipped a pragmatic OAuth2 surface: a custom `OAuth2TokenController` (~60 LOC) handling `client_credentials` only, paired with a custom `OAuth2ClientCredentialsTokenService` (~100 LOC) and a custom `OAuth2Principal` + `OAuth2TenantContextFilter`. Wave 22 (`v1.41.0`) hardened the JWK signing layer (DB persistence, AES-256-GCM envelope, quarterly rotation, `/.well-known/jwks.json`).

ADR-002 was written **before** the Wave 21 implementation slice landed. It commits to "Spring Authorization Server hosted in `sboot/`" with `OAuth2AuthorizationServerConfigurer`, `RegisteredClientRepository`, `OAuth2AuthorizationService`, `OAuth2TokenCustomizer<JwtEncodingContext>` — i.e. the full Spring Authorization Server shape. The actual Wave 21 implementation deliberately did NOT do that. It implemented the same wire-protocol behavior using a hand-rolled controller + service. The follow-up roadmap acknowledges this gap as Phase 3:

> **Phase 3 — Full Spring Authorization Server.** Goal: move from custom token endpoint to standard OAuth2 Authorization Server behavior. (...) Implement/plug registered client repository backed by current `oauth2_registered_client`. Implement authorization service backed by `oauth2_authorization`. Implement consent service backed by `oauth2_authorization_consent`.

Wave 25 needs `authorization_code + PKCE` + refresh-token-rotation + a consent UI to ship the MCP package and unblock user-delegated access. Two paths to get there:

- **Path X — Do Phase 3 first, THEN Phase 4 on top of Spring Authorization Server.** Migrate the custom controller to `OAuth2AuthorizationServerConfigurer`, then implement PKCE + refresh + consent using Spring's built-in flows (which already support PKCE, refresh rotation, and consent via `OAuth2AuthorizationConsentService`).
- **Path Y — Skip Phase 3 in Wave 25. Extend the custom controller to handle `authorization_code` and `refresh_token` grants. Keep the migration to Spring Authorization Server as a separate (mostly mechanical) Wave 26+ refactor.**

This ADR locks Path Y for Wave 25.

The decision is non-trivial because ADR-002 already committed to Spring Authorization Server. We are consciously deferring that commitment by one wave. We need to be honest about why.

---

## Constraints (immovable)

- **Multi-tenant defense in depth holds** (`AGENTS.md` rule #1). The `tenant_id` claim flow — derived from the user's currently active tenant at consent time, immutable per token — must work identically whether tokens come from the custom controller or Spring Authorization Server.
- **Wave 21 / Wave 22 PROD `client_credentials` integrations must keep working.** No re-issue of currently-valid tokens. No client_id / client_secret rotation forced on existing partners. Whatever we ship in Wave 25 must validate Wave 21-issued tokens until their natural expiry.
- **JWK signing infrastructure is locked by ADR-003** (`DatabaseJwkSource`, `JwkRotationScheduler`, AES-GCM envelope). Whatever signs tokens in Wave 25 must consume this same `JwtEncoder` bean — no parallel JWK source.
- **Two-chain `SecurityFilterChain` isolation** (`SecurityConfig.java` Order 1 / Order 2) is non-negotiable per ADR-002 §4. PKCE endpoints land on the public API chain; `/api/v1/me/granted-clients` lands on the first-party chain. We cannot collapse the two chains to make Spring Authorization Server's bean wiring simpler.
- **Migrations contract** (constitution Principle 11). `oauth2_authorization` and `oauth2_authorization_consent` tables already exist (Wave 21, `20260503090715-public-api-oauth2-foundation.xml`) with skeletal placeholder schemas. We extend with `<addColumn>` migrations; we never drop and recreate.
- **No new container, no new module.** Constitution Principle 1 ("Simplicity First") + ADR-002's "one auth substrate, one container" stand.
- **Time-to-ship matters for Wave 25.** Wave 24 (BYOK, spec 016) is in flight by another agent right now. The MCP package needs to ship before integration partners (Sigma demo, prospective customers) start asking for it. A multi-week Spring Authorization Server migration is not a Wave 25 fit.

---

## Options Considered

### Option A — Migrate to Spring Authorization Server first (Phase 3), then PKCE on top (Phase 4)

**Summary.** In a single wave: replace `OAuth2TokenController` + `OAuth2ClientCredentialsTokenService` with Spring's `OAuth2AuthorizationServerConfigurer`. Implement `RegisteredClientRepository` JPA, `OAuth2AuthorizationService` JPA, `OAuth2AuthorizationConsentService` JPA. Configure PKCE-required for public clients via `RegisteredClient.tokenSettings(...)`. Wire `OAuth2TokenCustomizer<JwtEncodingContext>` to inject `tenant_id` / `user_id` / `client_id` claims. Use Spring's built-in refresh-token-rotation (configurable via `TokenSettings.reuseRefreshTokens(false)`).

**Pros:**
- **One library handles every OAuth2 corner case.** Authorization code single-use, PKCE S256 verification, refresh rotation, reuse detection, consent persistence, `/oauth2/.well-known/oauth-authorization-server` discovery doc — all built-in. The custom-controller path requires us to implement each one.
- **ADR-002's commitment is honored.** No deferral of an already-locked decision.
- **Larger security review surface area is owned by the Spring Security team.** CVEs in Spring Authorization Server get patched by people whose full-time job is OAuth2 security.
- **Future flows (device_code, JWT bearer, token exchange RFC 8693) are configuration, not code.** Wave 26+ unlocks happen by flipping booleans.
- **OIDC discovery, JWKS, token introspection (RFC 7662), token revocation (RFC 7009) all ship in the same library.** We get them by adopting the configurer.

**Cons (decisive):**
- **Schema migration is non-trivial.** Spring Authorization Server's `JdbcOAuth2AuthorizationService` and `JdbcRegisteredClientRepository` expect specific table shapes (defined in `oauth2-authorization-schema.sql`, `oauth2-registered-client-schema.sql` in the spring-authorization-server jar). Our existing tables — `oauth2_registered_client` (custom shape from Wave 21), `oauth2_authorization` (skeletal placeholder, 9 columns), `oauth2_authorization_consent` (skeletal, 6 columns) — do not match Spring's schema. Adopting Spring requires either:
  - (a) Writing custom JPA implementations of `RegisteredClientRepository` / `OAuth2AuthorizationService` against our existing tables — but that defeats much of the "library handles it" pro because we're back to custom code.
  - (b) Migrating data from our tables to Spring's expected schema — non-trivial because `oauth2_registered_client` is the source of truth for live partner integrations and a renaming/reshaping migration with rollback that doesn't break PROD client_credentials traffic is several days of careful work.
- **The `OAuth2TokenCustomizer<JwtEncodingContext>` is a non-trivial integration point.** Our `tenant_id` claim derives from the user's currently active tenant at authorize-time (PKCE) or from the registered client's tenant column (client_credentials). Wiring this through Spring's customizer-chain requires understanding the `JwtEncodingContext` lifecycle, and the wiring needs separate logic for each grant type — same logic we'd write in the custom controller, just in a different shape.
- **Two-chain `SecurityFilterChain` isolation needs reverification.** ADR-002 §4 locks the chain order: public API chain (Order 1) owns `/api/public/v1/**`, `/oauth2/**`, `/.well-known/**`; first-party chain (Order 2) owns `/api/v1/**`. Spring Authorization Server's `OAuth2AuthorizationServerConfigurer.applyDefaultSecurity(http)` opinion-ates the chain layout in a way that has historically conflicted with custom chains in production reports (see Spring Authorization Server issue tracker). We'd need integration tests proving the chain ordering survives the Spring Auth Server bean wiring.
- **Time cost: 2-3 weeks for migration + PKCE on top vs. 1 week for extending the custom controller.** Wave 25 has Wave 24 (BYOK) shipping in parallel; doubling Wave 25's wall-clock cost stretches the wave from "one focused sprint" to "we still haven't shipped MCP." Per `mcp-vision.md`, MCP unlocks integration-partner conversations — every week of delay costs us partnership opportunities.
- **Mixed-version risk.** Spring Boot 3.x, Spring Authorization Server 1.4.x (verify against current via Context7 at implementation time). Spring Authorization Server's API surface has had mild breakage between 1.0 and 1.4. We'd need to pin a version, audit changelogs, and possibly hold back if Spring Boot pulls in an incompatible Spring Security minor.

**Reversal cost:** 1 quarter. Once Spring Authorization Server is deployed, every existing integration's tokens are signed by the same JWK but the issuer's surface (token endpoint behavior, error codes, headers) is now Spring-flavored. Reverting to the custom controller would be a re-issue ceremony for every active partner.

### Option B — Extend the custom `OAuth2TokenController` for PKCE + refresh-rotation (RECOMMENDED)

**Summary.** Add `grant_type=authorization_code` and `grant_type=refresh_token` branches to the existing `OAuth2TokenController`. New service classes (`PkceService`, `RefreshTokenService`, `OAuth2ConsentService`) handle the new logic. New controller `OAuth2AuthorizeController` handles `/oauth2/authorize`, `/oauth2/consent/approve`, `/oauth2/consent/deny`, `/oauth2/revoke`. New tables / extended tables via Liquibase (`oauth2_refresh_token`; `<addColumn>` to `oauth2_registered_client`, `oauth2_authorization`). The same `JwtEncoder` bean (consuming `DatabaseJwkSource` from ADR-003) signs all tokens. The same `OAuth2TenantContextFilter` reads the `tenant_id` claim downstream.

The custom controller grows from ~60 LOC to ~250 LOC. The total new code surface for Wave 25 is ~800 LOC across services + controllers + entity classes, plus the frontend consent page + i18n + MCP changes.

**Pros:**
- **Schema continuity.** We extend the existing `oauth2_registered_client` and `oauth2_authorization` tables in place. PROD `client_credentials` integrations continue without disruption. No data migration. Rollback per ADR-003 / ADR-002 patterns is mechanical (`<dropColumn>` for the additions; the new `oauth2_refresh_token` table is just dropped).
- **Time-to-ship.** Wave 25 wall-clock is the time to write the new flows (PKCE verification, refresh rotation, consent UI), not the time to migrate to a new library AND write the new flows. Estimated 1 week dev + 1 week tests + 1 week MCP integration vs. 3-4 weeks for Option A.
- **Reusable code already exists.** `OAuth2ClientCredentialsTokenService.issueClientCredentialsToken(...)` is the template for `issueAuthorizationCodeToken(...)` and `issueRefreshToken(...)`. Same `JwtEncoder`, same `JwtClaimsSet.builder()` pattern, same `RSAKey active = jwkSource.activeSigningKey()` kid binding. The marginal LOC for each new grant type is ~30.
- **Two-chain isolation untouched.** No risk of `OAuth2AuthorizationServerConfigurer.applyDefaultSecurity(http)` colliding with our `Order(1)` chain. We register new endpoint paths in the existing chain via `requestMatchers(...)`.
- **Custom claim shape stays in our hands.** `tenant_id`, `user_id`, `client_id` claims are written by the same `JwtClaimsSet.builder()` calls we already maintain. No `OAuth2TokenCustomizer<JwtEncodingContext>` ceremony — just service-layer code we already understand.
- **Reversal cost to Option A is intentionally low.** ADR-005 designs the table schemas and service interfaces such that a Wave 26+ migration to Spring Authorization Server is a mechanical refactor: `oauth2_authorization` columns map 1:1 onto Spring's `JdbcOAuth2AuthorizationService` schema (we deliberately match Spring's column names where they don't conflict — `principal_name`, `authorization_grant_type`, `attributes`, `state`, `authorized_scopes`, etc.); `oauth2_refresh_token` becomes either a side table or its data migrates into `oauth2_authorization.refresh_token_value` + `refresh_token_metadata` columns Spring expects.

**Cons:**
- **We own every OAuth2 corner case.** Authorization code single-use enforcement, PKCE S256 verification, refresh rotation, reuse detection, RFC 7009 revoke semantics — all hand-implemented. Each is a known footgun. Bugs in any of them are CVE-class for our users.
- **No automatic OIDC discovery.** Spring Authorization Server ships `/oauth2/.well-known/oauth-authorization-server` for free; we don't get that. Mitigation: Wave 26+ adds it explicitly when the first external resource server needs it (per ADR-003 §"What this decision does NOT decide").
- **No automatic token introspection (RFC 7662).** Mitigation: not needed in Wave 25; the resource server (same JVM) reads JWT directly via the `oauth2ResourceServer.jwt(...)` decoder.
- **Code volume on our side.** ~800 LOC of new auth code is more than zero. Mitigation: every line is in a sub-package (`backend/.../oauth2/`) with focused unit tests. Compare to ADR-001's multi-tenant filter — also custom, also ~500 LOC, also production-stable for two waves.
- **Spring Authorization Server's larger security review surface area is forfeited for Wave 25.** Mitigation: pin to RFCs (6749, 7636, 7009, 6819, 8252) and OAuth 2.0 Security BCP. Run a security review pass before PROD deploy. Plan migration to Spring Authorization Server in Wave 26+ once we have wall-clock headroom.

**Reversal cost:** 1 sprint to migrate to Option A in Wave 26+. The schemas align deliberately so Spring's `JdbcOAuth2AuthorizationService` reads our existing rows with minor adapter code. Live PROD tokens stay valid because the JWK signing key is unchanged.

### Option C — Hybrid: Use Spring Authorization Server ONLY for the authorize endpoint and consent persistence; keep the custom controller for the token endpoint

**Summary.** Leverage Spring Authorization Server's `/oauth2/authorize` flow + consent UI integration, but route token issuance through the existing custom controller. The two halves communicate via the `oauth2_authorization` table.

**Pros:**
- **Authorize flow is the hairy part of OAuth2.** PKCE, redirect_uri allowlisting, state preservation, consent UX integration — Spring handles all of these. We'd still write a custom token endpoint where our `tenant_id` claim logic lives.

**Cons (decisive):**
- **Two engines fighting for one table.** Spring's authorize endpoint writes `oauth2_authorization` rows in Spring's column shape; our custom token endpoint reads them. Schema drift between Spring versions is a permanent maintenance hazard.
- **Not actually less code.** We still write the custom token controller PLUS the integration glue between Spring's authorize endpoint and our service layer. Total LOC is comparable to Option B with strictly more complexity.
- **Defeats the "two-chain isolation" guarantee.** Spring Authorization Server's `applyDefaultSecurity` adds filters to the chain in ways we don't fully control. Mixing our two-chain layout with Spring's opinions is the worst of both worlds.

**Reversal cost:** 1-2 sprints. Migrating fully to Option A is harder from this state than from Option B, because the table contracts are entangled.

### Option scoring

| Criterion (weight) | A: Full Spring Auth Server | B: Extend custom (rec) | C: Hybrid |
|---|---|---|---|
| Time-to-ship Wave 25 (3) | 5 | 1 | 4 |
| Schema continuity / no PROD disruption (3) | 4 | 1 | 3 |
| Long-term security review surface (2) | 1 | 4 | 3 |
| Code volume on our side (2) | 1 | 3 | 4 |
| Reversibility (1 sprint vs longer) (2) | 5 | 1 | 4 |
| ADR-002 alignment (commitment honoring) (1) | 1 | 4 | 3 |
| Avoids fighting Spring Authorization Server's chain opinions (2) | 4 | 1 | 5 |
| **Weighted total (lower = better)** | **48** | **27** | **51** |

Lower is better. Option B wins on time-to-ship + schema continuity + reversibility, even though it concedes some long-term review surface. The fact that we can mechanically migrate to Option A in Wave 26+ keeps the long-term cost bounded.

---

## Decision

**We pick Option B: extend the custom `OAuth2TokenController` to handle `authorization_code` + PKCE + `refresh_token` grants in Wave 25, ship the consent UI as a React route under the existing frontend, and defer the migration to Spring Authorization Server (Phase 3 of the follow-up roadmap) to Wave 26+ as an explicitly mechanical refactor.**

Three things tip the scale:

1. **Wave 25 must ship the MCP package.** Per `mcp-vision.md` and `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md`, MCP is the unlock for integration-partner conversations. Adding 2-3 weeks of Spring Authorization Server migration cost in front of that ship is wrong product-prioritization. PKCE is a contained problem solvable in ~1 week of focused dev time.
2. **The schemas align deliberately.** ADR-005's `oauth2_authorization` extensions match Spring's `JdbcOAuth2AuthorizationService` column names where possible (`principal_name`, `authorization_grant_type`, `state`, `authorized_scopes`, `attributes_json`). `oauth2_refresh_token` is a side table that maps cleanly to Spring's `refresh_token_value` + `refresh_token_metadata` columns. The Wave 26+ migration is mechanical, not a rewrite.
3. **The hand-rolled code is small and audit-friendly.** ~800 LOC across well-bounded services (`PkceService`, `RefreshTokenService`, `OAuth2ConsentService`, two controllers). Compare to multi-tenant filter (custom, ~500 LOC, two waves stable) or `KeyEnvelopeService` (custom, audited, AES-GCM). Custom code is not always wrong; it's wrong when the alternative is materially less risk for similar effort. Here, the alternative (Option A) is materially MORE effort in Wave 25, so the choice is straightforward.

This decision deliberately marks ADR-002's "Spring Authorization Server" commitment as **Wave 26+ deferred**, NOT abandoned. The migration is on the roadmap. Wave 25 just doesn't pay for it.

---

## Consequences

### Positive

- **Wave 25 ships in 1 sprint instead of 2-3.** MCP package goes to npm, integration-partner conversations unblock.
- **PROD `client_credentials` integrations zero-disruption.** No re-issue, no client_id changes, no schema migration of live partner data.
- **Two-chain isolation provably preserved.** No Spring Authorization Server filter wiring to verify against ADR-002 §4.
- **`tenant_id` claim logic stays in plain Java.** No `OAuth2TokenCustomizer<JwtEncodingContext>` ceremony; service-layer code we already understand.
- **Consent UI is a React route, not a Spring-themed page.** Theming, i18n (en + pt-BR), MUI integration all match the rest of the app.
- **Mechanical migration path to Option A preserved.** Schema column names match Spring's expected shapes where possible; Wave 26+ effort is bounded.

### Negative

- **We own every OAuth2 footgun.** Authorization code replay, PKCE plaintext fallback, refresh-token reuse detection, redirect_uri glob abuse — each is a CVE-class bug if implemented wrong. Mitigation: pinned to RFC numbers in spec.md acceptance criteria; integration tests for each failure mode; security review pass before PROD.
- **No automatic OIDC discovery / token introspection / RFC 8693 in Wave 25.** Mitigation: scope creep prevention. Each is a Wave 26+ candidate when a real consumer asks.
- **ADR-002's "Spring Authorization Server" commitment is deferred by one wave.** Mitigation: explicit Wave 26+ entry on the roadmap, schemas designed for mechanical migration, this ADR documents the deferral.
- **Larger Spring Security CVE surface owned in-house for ~6 months.** Mitigation: subscribe to Spring Security advisories regardless (we already have to for the resource server side). Add a security-review checkpoint to the Wave 26+ migration.
- **Custom token endpoint behavior may drift from spec compliance over time.** Mitigation: integration tests assert RFC 7807 problem-details for every documented OAuth2 error code; CI runs them on every commit.

### Neutral

- We do **not** change the JWK signing infrastructure. ADR-003 stands. `DatabaseJwkSource` + AES-GCM envelope + quarterly rotation + `/.well-known/jwks.json` continue unchanged.
- We do **not** change ADR-002's two-chain `SecurityFilterChain` isolation. New endpoints land in the existing chains.
- We do **not** change ADR-004's BYOK encryption pattern. `KeyEnvelopeService` is unrelated to OAuth2 token signing.
- We do **not** introduce a new module / package / container. New code lives in `backend/.../oauth2/` and `frontend/src/pages/oauth2/`.

---

## What this decision does NOT decide

- **When Wave 26+ migrates to Spring Authorization Server.** Out of scope. Trigger conditions: (a) we need OIDC discovery for a real external consumer, (b) we add `device_code` grant and the custom controller is approaching 500 LOC, (c) a security review recommends it. Whichever fires first, the migration ADR (let's pre-allocate ADR-007) takes over.
- **Whether to ship `device_code` (RFC 8628) in the custom controller path or wait for Spring Authorization Server.** Out of scope for this ADR. If Wave 26 happens before `device_code` becomes urgent, that wave's migration covers it for free.
- **OIDC discovery doc shape.** Out of scope. ADR-003 already deferred the discovery doc; this ADR doesn't change that.
- **Refresh-token sliding-window expiry.** Spec 017 §"Out of Scope" defers it. This ADR also defers it. Wave 26+ candidate.
- **Per-tenant token-binding (e.g. IP allowlist on token use).** Spec 017 risks discussion mentions it; out of scope here.
- **Whether to publish `@fhgomes/interview-me-mcp` to Smithery automatically or manually.** Spec 017 open question #3. Distribution mechanics, not architecture.
- **MCP transport choice (stdio + HTTP) — already decided in `mcp-vision.md` and reaffirmed in spec 017.** Not an architectural decision; an implementation choice.

---

## Validation plan

How we'll know within 8 weeks whether this was the right call:

1. **By week 1 (post-DEV deploy):** Integration tests green for `RefreshTokenReuseDetectionTest`, `AuthorizationCodeReplayTest`, `RedirectUriGlobMatchingTest`, `PkceVerifierMismatchTest`, `LoginReturnToValidationTest`. CI runs them on every commit.
2. **By week 2 (post-PROD deploy):** First non-Fernando MCP user completes `interview-me-mcp login` against PROD. `oauth2_audit_log` shows the consent grant. No 5xx errors in the authorize flow.
3. **By week 4:** ≥ 5 unique public clients registered (M-1 from spec.md). At least one third-party CLI / agent uses PKCE successfully.
4. **By week 6:** First refresh-rotation reuse-detection event fires in PROD audit log. Family revoked successfully. No partner contacts support claiming "my token suddenly stopped working" (signals the reuse-detection is too aggressive).
5. **By week 8:** Total custom-OAuth2 LOC measured. If >1500 LOC (vs. ~800 estimated), trigger a "promote to Spring Authorization Server" review — the custom code is outgrowing the cost-benefit envelope.
6. **Failure signals:** (a) any spec-compliance bug found by an integration partner that Spring Authorization Server would have caught for free; (b) refresh-rotation false positive (a legit token marked as reuse-detected); (c) integration-partner blocked on a feature that Spring Authorization Server would unlock with one config flag (e.g. token introspection, OIDC discovery). Any of these accelerates the Wave 26+ migration to Wave 26-now.

---

## Reversal cost

**1 sprint.**

If Option B proves too brittle and Option A becomes the right call (e.g. a customer requests OIDC discovery, or a security review demands it), the migration path is:

1. Add Spring Authorization Server dependency to `sboot/build.gradle.kts`.
2. Implement `RegisteredClientRepository` JPA over our existing `oauth2_registered_client` (now extended with `client_type`, `requires_pkce`, `auto_grant_consent`).
3. Implement `OAuth2AuthorizationService` JPA over our existing `oauth2_authorization` (now extended with PKCE columns). Map column names; add adapter rows for any Spring-expected fields not present (most are present by design).
4. Implement `OAuth2AuthorizationConsentService` JPA over `oauth2_authorization_consent`.
5. Add `OAuth2TokenCustomizer<JwtEncodingContext>` for `tenant_id` / `user_id` / `client_id` claims (the same logic the custom service writes today).
6. Replace `OAuth2TokenController` and `OAuth2AuthorizeController` with `OAuth2AuthorizationServerConfigurer.applyDefaultSecurity(http)` in a new `Order(0)` filter chain (above the existing public API chain).
7. Run integration tests; assert tokens issued by the new path validate identically to tokens issued by the custom path during the transition window.
8. Decommission the custom controllers + services after a 14-day overlap window (matches ADR-003's JWK rotation overlap pattern).

The transition is mechanical because:
- The JWK signing material is unchanged (ADR-003 — `DatabaseJwkSource` plugs into Spring's `JwtEncoder` the same way it plugs into the custom service).
- The schemas were designed for this migration (`principal_name`, `authorization_grant_type`, `authorized_scopes`, `state`, `attributes` columns map 1:1 onto Spring's `JdbcOAuth2AuthorizationService`).
- Existing PROD tokens (signed with the existing JWK kid) keep validating throughout.

---

## References

- `specs/015-public-apis-oauth2/spec.md` §"Token Issuance" and §"OAuth2 Flows".
- `specs/015-public-apis-oauth2/adr-002-public-api-oauth2.md` §1 ("Spring Authorization Server in-app") — the commitment Wave 25 explicitly defers by one wave.
- `specs/015-public-apis-oauth2/adr-003-jwk-rotation.md` — JWK infra consumed unchanged.
- `specs/016-byok-llm-provider/adr-004-byok-encryption.md` — precedent for "extend in place rather than migrate" when crypto material is involved.
- `specs/017-pkce-consent-mcp/spec.md` §"Surface Area" — the new endpoints + tables this ADR's Option B implements.
- `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md` Phase 3 (deferred), Phase 4 (chosen path), Phase 9 (MCP, gated on Phase 4).
- `backend/src/main/java/com/interviewme/controller/OAuth2TokenController.java` — current custom controller (~60 LOC) being extended.
- `backend/src/main/java/com/interviewme/service/OAuth2ClientCredentialsTokenService.java` — current custom service (~100 LOC); template for new grant-type services.
- `sboot/src/main/java/com/interviewme/config/SecurityConfig.java` — two-chain isolation that this ADR preserves.
- RFC 6749 (OAuth 2.0) §4.1 (authorization code grant), §6 (refresh token), §10.5 (code replay).
- RFC 7636 (PKCE) §4.4 (S256 mandatory; `plain` rejected).
- RFC 7009 (OAuth 2.0 Token Revocation).
- RFC 6819 (OAuth 2.0 Threat Model) §5.2.2.3 (refresh token rotation + reuse detection).
- OAuth 2.0 Security Best Current Practice (`draft-ietf-oauth-security-topics-29`) §2.1 (PKCE), §4.13 (refresh rotation), §4.1.1 (redirect_uri matching), §4.2 (open redirect prevention).
- RFC 8252 (OAuth 2.0 for Native Apps) — guidance for public clients on desktop / mobile / CLI.
- [Spring Authorization Server reference](https://docs.spring.io/spring-authorization-server/reference/) — the path Wave 26+ takes (verify exact version against current Spring Boot 3.x via Context7 at migration time).
- Spring Authorization Server `oauth2-authorization-schema.sql`, `oauth2-registered-client-schema.sql`, `oauth2-authorization-consent-schema.sql` — the table shapes our schemas align toward.
