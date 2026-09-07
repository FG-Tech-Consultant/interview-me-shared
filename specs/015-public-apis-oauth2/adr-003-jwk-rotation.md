# ADR-003: Persist OAuth2 JWK signing keys in Postgres with quarterly rotation and 14-day overlap

**Spec:** specs/015-public-apis-oauth2/spec.md
**Status:** Proposed
**Decision date:** 2026-05-06
**Deciders:** Architect agent + Fernando
**Related:** ADR-002 (public API + OAuth2 architecture — locks Spring Authorization Server, RS256, env-backed JWK with quarterly rotation as a forward-looking commitment), `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md` Phase 2.

---

## Context

The Wave 21 first slice (`v1.40.0`, uncommitted) shipped a working `client_credentials` grant with RS256-signed JWTs. The signing keypair, however, is generated **in `OAuth2JwtConfig.oauth2RsaKey()` via `KeyPairGenerator.generateKeyPair()` on every Spring context start**:

```java
// sboot/src/main/java/com/interviewme/config/OAuth2JwtConfig.java (current)
KeyPair keyPair = generator.generateKeyPair();
return new RSAKey.Builder((RSAPublicKey) keyPair.getPublic())
        .privateKey((RSAPrivateKey) keyPair.getPrivate())
        .keyID(UUID.randomUUID().toString())
        .build();
```

Consequences of the current shape:

1. **Every restart invalidates every outstanding access token.** A `docker compose up -d` rolling deploy revokes every integration's tokens for the duration of the JWT TTL window, no matter how short the deploy is. In a single-node compose deploy this is also the entire fleet — no "old replica still has the old key" cushion.
2. **There is no `kid` continuity.** The `JwkSource` only ever knows about one key, and that key's `kid` is a fresh random UUID per boot. Resource servers have no way to keep accepting "the previous key" while the new one rolls out.
3. **There is no JWKS endpoint** (`/.well-known/jwks.json`). Future resource servers (the MCP repo's HTTP transport, third-party JWT validators, SDK-side offline verification) cannot discover the public key. Today the resource server filter is in-process and reads the `RSAKey` bean directly, which works only because the issuer and the resource server are the same JVM.
4. **There is no rotation procedure.** ADR-002 promised "quarterly rotation with 14-day overlap" as the production target; it was never implemented because the in-memory key punted the question.

Phase 9 (MCP), Phase 8 (SDK generation), and Phase 6 (rate limiting + audit) all assume tokens that survive an app restart and a JWKS endpoint that external verifiers can poll. We must close this gap before any of those phases ships, and ideally as part of the same commit that lands the Wave 21 slice — because the slice is uncommitted, we can change the key persistence shape without a backward-compatibility burden.

This ADR locks **where the signing key lives in PROD**, **how `kid` is assigned**, and **how rotation overlaps active and previous keys** so resource servers can validate tokens issued by the previous active key for 14 days after rollover.

---

## Constraints (immovable)

- **Single-node Docker Compose, two environments** (DEV `8081` / PROD `8080`). No Vault, no AWS KMS, no GCP KMS in scope. Per `CLAUDE.md`, secrets pattern is `.env` files (gitignored) and `interview-me-prj/docker-compose.yml` / `others/docker/compose.yaml` injection.
- **Multi-tenant defense in depth holds** (`AGENTS.md` rule #1) regardless of where the key lives — the `tenant_id` claim in the signed token is the source of truth, and key-rotation cannot break that signing.
- **Migrations contract** (constitution principle 10, `liquibase-guidelines.md`): if a key is persisted in Postgres, it ships as a timestamp-named Liquibase changeset under `sboot/src/main/resources/db/changelog/`, with a `<rollback>`.
- **Zero downtime rotation.** A quarterly rotation must not invalidate live tokens. The active signing key flips, but the previous key stays in the JWKS for the overlap window so existing tokens (1h TTL, refresh tokens up to 30d) keep validating until they expire naturally.
- **JWKS endpoint must be reachable through nginx** under the existing subpath (`/interviewme-app/.well-known/jwks.json`). Cloudflare in front, no auth on this path — JWKS is public by design.
- **No new container.** ADR-002 already locked "one auth substrate, one container." This ADR cannot add a sidecar.
- **The PROD key cannot live in the main repo or in the `frontend/` build artifacts.** AGENTS.md "never commit secrets, IPs, or operational hardening notes" — the leak history of `SECURITY-HARDENING-PLAN.md` is the precedent.

---

## Options considered

### Option A — RSA key files mounted via Docker volume from host filesystem

**Summary.** Generate RSA-2048 keypairs once per environment with `openssl`, drop them at `/home/unando/.openclaw/interviewme/keys/active.pem` + `previous.pem` on the host, mount read-only into the container at `/run/secrets/jwk/`, configure Spring with `interviewme.oauth2.jwk.active-path` + `interviewme.oauth2.jwk.previous-path`. Rotation = generate new file, swap the symlinks, `docker compose restart`.

**Pros:**
- Keys never touch git, never touch the DB, never appear in any logging path.
- Trivial to back up alongside other host-level secrets (already a pattern for nginx certs in `/home/unando/.openclaw/nginx/`).
- Offline-readable for incident response (`openssl rsa -text < active.pem` in a shell — no DB query needed).
- Filesystem permissions (`chmod 600`, `chown unando:unando`) are well-understood blast-radius controls.

**Cons:**
- **Rotation requires container restart** to re-read the file (Spring's `@Configuration` beans are constructed once at startup). This is a real ops cost — every quarter Fernando does a controlled restart, which is a 30-90s service blip on a single-node deploy.
- **Two-host coordination** when DEV and PROD are different hosts (not currently — both on `69.62.91.201` — but if PROD ever moves, the runbook breaks).
- **No multi-node story.** The day we put PROD behind two app instances, file-mounted keys must be either replicated to every node or moved to a shared secret store. Reversal cost is real.
- **Liquibase changeset is empty** — no schema, just config. Slightly off-pattern vs. how the codebase normally tracks "production state."

**Reversal cost:** 1 sprint. Migrating from file-mount to DB-persisted is mechanical (read PEMs, insert as DB rows, swap loader bean, deploy).

### Option B — Base64-encoded PKCS8 in `.env` env var

**Summary.** Generate the RSA-2048 keypair, base64-encode the PKCS8 DER private key, store as `OAUTH2_JWK_ACTIVE_PRIVATE_KEY_B64` and `OAUTH2_JWK_PREVIOUS_PRIVATE_KEY_B64` (plus matching `_PUBLIC_KEY_B64` and `_KID` per slot) in `interview-me-prj/.env` (gitignored) and `interview-me-prj/others/docker/.env`. Spring reads via `@Value("${OAUTH2_JWK_ACTIVE_PRIVATE_KEY_B64}")`, decodes, builds the `RSAKey`. Rotation = generate new keypair, edit `.env`, `docker compose up -d`.

**Pros:**
- Matches the existing secret-management pattern (`.env` is already where DB passwords, mail creds, LLM proxy URLs live).
- Zero new infra. No DB schema change. No new mount.
- ADR-002 actually pre-committed to this shape ("private key in env (`OAUTH2_JWK_PRIVATE_KEY`), public key in env (`OAUTH2_JWK_PUBLIC_KEY`)") — this option is the path of least surprise vs. ADR-002.

**Cons:**
- **`.env` files are append-only in practice.** Nobody writes a tool to safely edit them. Quarterly rotation = manual `vim .env` edits with high risk of typo, accidental commit (gitignore protects this, but human error is real).
- **A 2048-bit RSA key in PKCS8 is ~1.7KB base64.** Two slots (active + previous) plus public twins = ~7KB of `.env` content that is impossible to visually verify. Diffing rotation changes is not human-readable.
- **`docker compose config` will print the keys to stdout.** Anyone with shell on the host running that command leaks the private key into terminal history. Filesystem mode (Option A) makes this leakage harder by default (`/run/secrets/` is not in any common diagnostic command's output).
- **Same restart-required behavior as Option A** (env vars are read at process start) but now via a more error-prone editing surface.
- **Prone to accidental commit.** Even with `.env` in `.gitignore`, a developer could `cat .env >> some-debug-doc.md` and not realize. The `SECURITY-HARDENING-PLAN.md` leak is the lived precedent for this exact failure.

**Reversal cost:** 1 sprint, same as Option A.

### Option C — Persist in DB table `oauth2_signing_key` with active/standby/retired flags (RECOMMENDED)

**Summary.** Liquibase migration creates `oauth2_signing_key (kid, public_key_pem, private_key_pem_encrypted, status, activated_at, retires_at, created_at)`. `status ∈ {ACTIVE, PREVIOUS, RETIRED}`. Exactly one row is `ACTIVE` (used to sign new tokens), zero or one row is `PREVIOUS` (still in JWKS for 14 days for verification), all older rows are `RETIRED` (kept for forensics, not exposed in JWKS). The private key column is encrypted at rest with AES-256-GCM using a master key from env (`OAUTH2_JWK_MASTER_KEY_B64`, 32 bytes base64). Spring reads via a `JwkSource` that queries this table at startup AND refreshes on a 5-minute schedule, so rotation does not require a restart.

A new Spring-scheduled bean `JwkRotationScheduler` runs daily at 03:00 UTC and:
1. If the `ACTIVE` key's `activated_at` is older than 90 days, generate a new RSA-2048 keypair, insert as a new `ACTIVE` row, demote the old `ACTIVE` to `PREVIOUS`, set the new `PREVIOUS.retires_at = now() + 14 days`.
2. Demote any `PREVIOUS` row whose `retires_at` is in the past to `RETIRED`.
3. The JWKS endpoint exposes `ACTIVE` ∪ `PREVIOUS` only.

**Pros:**
- **Zero-downtime rotation.** No restart needed — the running process picks up the new `ACTIVE` row on the next 5-minute refresh tick. Existing tokens signed with the old `kid` still validate because the old key is in `PREVIOUS` for 14 days.
- **Audit-friendly.** Every rotation leaves a row. `oauth2_signing_key` becomes the source of truth for "which key signed which `kid`" — useful when investigating a token-replay incident months after the fact.
- **One source of truth across DEV and PROD** by environment (each environment has its own DB). No file-vs-env-vs-DB drift.
- **Liquibase rollback is well-defined** (`<dropTable tableName="oauth2_signing_key"/>` falls back to environment variables via the same env-var loader Option B describes — kept as a safety net, not the primary path).
- **Multi-node-future-proof.** When PROD eventually grows to two app instances, both read from the same DB and stay key-consistent automatically. No replication, no cron drift.
- **The encryption-at-rest key (`OAUTH2_JWK_MASTER_KEY_B64`) is small (32 bytes base64 = 44 chars), fixed for the life of the install, never rotates.** A human can confidently put it in `.env` and not touch it for years. Rotating *that* key is a separate (rare) operation that does require a coordinated re-encrypt + restart, but its rotation cadence is "after a host compromise," not quarterly.

**Cons:**
- **Most code to write.** New table, new entity, new repository, new `JwkSource` impl, new scheduled bean, new master-key-decryption helper, new admin endpoint to trigger rotation manually for emergency rotation. Estimated ~400 LOC + tests vs. ~50 LOC for Option A. Roughly 2-3 days dev + tests vs 0.5 day for A.
- **Encryption-at-rest correctness is on us.** AES-GCM is well-understood, but bugs in IV generation or AAD handling are CVE-class. We accept this risk because the alternative (storing the PEM cleartext in the DB) is worse: a `pg_dump` leak (which has happened to projects like ours) would expose every signing key forever. With AES-GCM, the dump is useless without `OAUTH2_JWK_MASTER_KEY_B64`, which lives only in `.env` on the host.
- **Two secrets instead of one.** The DB password (existing) and the master key (new). Both must be in `.env`. Operational care is real.
- **Scheduler-driven rotation can fire unexpectedly** (e.g. clock skew, daylight-saving). Mitigated by idempotency: the rotation check compares `activated_at + 90d` to `now()`, and only acts if past — drift in either direction just delays the rotation by a day, never duplicates it.

**Reversal cost:** 1 sprint to revert to Option A or B (read all keys, dump to PEM files / `.env`, swap loader bean). The DB schema can be left in place during the unwind — it's just unused.

### Option D — External secrets manager (Vault / AWS Secrets Manager / Doppler)

**Summary.** Run HashiCorp Vault as a sidecar (or use AWS Secrets Manager via the OCI compute IAM role we don't have). Spring reads keys via `spring-cloud-vault` or AWS SDK at startup and refresh.

**Pros:**
- **Industry-standard.** This is the "right" answer for a 50-engineer org running Kubernetes in three regions.
- **Centralized rotation, audit log, IAM-bound access.** Vault knows who read which secret when.
- **Multi-node, multi-cloud, multi-environment trivially.**

**Cons (decisive for v1.40.0):**
- **New deploy unit.** Vault adds a container, a storage backend, a separate upgrade/backup cycle, a separate alerting surface. We currently have nginx + app + Postgres + (optional) Redis. Adding Vault is a 30-50% increase in operational surface area for a single feature.
- **Bootstrap problem.** Vault needs to be unsealed at every restart (or have auto-unseal configured against KMS, which we don't have). Single-node compose makes this awkward — you can't unseal Vault from inside the same compose stack without circular dependencies.
- **Dev-mode Vault loses keys on restart.** Same problem we have today, just moved.
- **Cost.** Self-hosted Vault is free, but the ops time cost is real. SaaS (HCP Vault, Doppler) is $50-200/mo for our scale — affordable, but adds a vendor to security review.
- **YAGNI for v1.40.0.** Phase 6 (rate limiting + audit), Phase 4 (PKCE consent UI), Phase 9 (MCP) all deliver more user-facing value per dev-day than Vault does. The day we have multi-region or multi-customer-host deployments, Vault becomes worth it. Today it does not.

**Reversal cost:** 1 quarter (containers, runbooks, env vars, monitoring all need to be undone).

### Option scoring

| Criterion (weight) | A: Files | B: env-var PEM | C: DB-persisted (rec) | D: Vault |
|---|---|---|---|---|
| Ops burden (3) | 2 | 3 | 2 | 5 |
| Rotation ergonomics (3) | 3 | 4 | 1 | 2 |
| Key compromise blast radius (3) | 2 | 3 | 2 | 1 |
| Restart-survival (2) | 1 | 1 | 1 | 1 |
| Single-node-now / multi-node-later (2) | 3 | 3 | 1 | 1 |
| Time-to-ship (2) | 1 | 1 | 3 | 5 |
| **Weighted total (lower = better)** | **31** | **38** | **27** | **48** |

Lower is better. Option C wins on rotation ergonomics + future-proofing despite costing more dev time.

---

## Decision

**We pick Option C: persist signing keys in `oauth2_signing_key` with AES-256-GCM encryption-at-rest, scheduled quarterly rotation, and a 14-day `PREVIOUS` overlap window.**

The rotation ergonomics — specifically the ability to rotate without restarting the JVM — is the single criterion that flips this from Option A. Quarterly is not "rare enough that a 60s restart is acceptable" when the same restart also kicks every active integration's connection-keepalive and any in-progress LLM-streaming response. As Phase 9 MCP traffic ramps up, restart-as-rotation becomes a customer-visible event we should not have to apologize for.

The complexity cost (Option C is the most code) is paid down once, in Wave 21. After that, rotation is hands-off — the scheduler runs nightly, the rotation lands on its own roughly every 90 days, the `PREVIOUS` slot ages out automatically. No quarterly calendar reminder, no shell-into-container ritual, no "did Fernando remember to update the env var" post-mortem.

---

## Implementation outline

### Schema (Liquibase)

New changeset: `sboot/src/main/resources/db/changelog/20260506120000-add-oauth2-signing-key.xml`

```xml
<createTable tableName="oauth2_signing_key">
    <column name="kid" type="VARCHAR(64)"><constraints primaryKey="true" nullable="false"/></column>
    <column name="public_key_pem" type="TEXT"><constraints nullable="false"/></column>
    <column name="private_key_ciphertext" type="BYTEA"><constraints nullable="false"/></column>
    <column name="private_key_iv" type="BYTEA"><constraints nullable="false"/></column>
    <column name="status" type="VARCHAR(16)"><constraints nullable="false"/></column>
    <column name="activated_at" type="TIMESTAMPTZ"><constraints nullable="false"/></column>
    <column name="retires_at" type="TIMESTAMPTZ"/>
    <column name="created_at" type="TIMESTAMPTZ" defaultValueComputed="NOW()"><constraints nullable="false"/></column>
</createTable>
<createIndex tableName="oauth2_signing_key" indexName="idx_oauth2_signing_key_status">
    <column name="status"/>
</createIndex>
<rollback><dropTable tableName="oauth2_signing_key"/></rollback>
```

`status` enum-as-string: `ACTIVE | PREVIOUS | RETIRED`. Exactly one `ACTIVE` row enforced by partial unique index in a follow-up changeset (`CREATE UNIQUE INDEX ... WHERE status = 'ACTIVE'`).

### `kid` strategy

`kid = "v1-{yyyyMMdd}-{8charHex}"` where the date is `activated_at` truncated to UTC day, and the suffix is the first 8 chars of `SHA256(public_key_der)`. Examples: `v1-20260506-a3f2c1b9`, `v1-20260805-7d4e0f12`.

This format is:
- Sortable by date (operational diagnostics — "which `kid` was active in August").
- Deterministic given the public key (reproducible from a `pg_dump`).
- Versioned (`v1-` prefix) so a future format change is a new prefix, not a breaking parse.

Random UUID was rejected: not human-scannable, no time-ordering, harder to grep in logs.

### `OAuth2JwtConfig.java` shape (target — not implemented in this ADR)

The current `oauth2RsaKey()` `@Bean` is replaced. New shape:

- `OAuth2SigningKeyRepository` — JPA repo over `oauth2_signing_key`.
- `KeyEnvelopeService` — wraps AES-256-GCM encrypt/decrypt using the master key from `${OAUTH2_JWK_MASTER_KEY_B64}` env var.
- `DatabaseJwkSource implements JWKSource<SecurityContext>` — on construction loads `ACTIVE ∪ PREVIOUS`, decrypts privates, builds `JWKSet`. A `@Scheduled(fixedDelay = 5min)` method refreshes from DB. Selecting the signing key for a new token = the row with `status = 'ACTIVE'`. Verification = any row in the loaded set whose `kid` matches.
- `JwkRotationScheduler` — `@Scheduled(cron = "0 0 3 * * *", zone = "UTC")`. Logic in Option C summary.
- `JwksEndpointController` — `GET /.well-known/jwks.json` returns `JWKSet.toPublicJWKSet().toJSONObject()` from the loaded set, content-type `application/jwk-set+json`, `Cache-Control: public, max-age=3600`.

Bootstrap: a new `JwkBootstrapRunner implements ApplicationRunner` (only runs in PROD/DEV profiles, not test) detects an empty `oauth2_signing_key` table and seeds an initial `ACTIVE` row by generating a fresh RSA-2048 keypair. Test profile keeps a deterministic in-memory key for repeatability — this is the only place the current `OAuth2JwtConfig` shape survives.

### JWKS endpoint surface

Path: `/.well-known/jwks.json` → reachable at `https://apps.fhgomes.com/interviewme-app/.well-known/jwks.json` and `https://dev-apps.fhgomes.com/interviewme-app/.well-known/jwks.json`.

Filter chain placement: first `SecurityFilterChain` (Order 1) in `SecurityConfig.java` — the public API chain — gets a new `permitAll()` matcher for `/.well-known/**`. Already aligned with ADR-002 §4 ("public API chain matches `/api/public/v1/**`, `/oauth2/**`, `/.well-known/**`").

No nginx config change required: the existing `/interviewme-app/` proxy_pass passes through `.well-known` as-is.

### Issuer config

- DEV: `interviewme.oauth2.issuer = https://dev-apps.fhgomes.com/interviewme-app`
- PROD: `interviewme.oauth2.issuer = https://apps.fhgomes.com/interviewme-app`

Set as `application-dev.yml` / `application-prod.yml` properties, surfaced as the `iss` claim in every issued token and as the `issuer` field in any future OIDC discovery doc (`/.well-known/openid-configuration` — out of scope for this ADR but the issuer constant must be ready).

### Environment variables (new)

- `OAUTH2_JWK_MASTER_KEY_B64` — 32 bytes base64 (44 chars). Generated once per environment with `openssl rand -base64 32`. Goes in `.env` for both DEV and PROD compose. **Never rotates on a schedule** — only after a host compromise, and that is a separate runbook.
- `INTERVIEWME_OAUTH2_ISSUER` — full issuer URL. Per-environment.

Both are added to `.env.example` (committable) with placeholder values.

### Quarterly rotation runbook

Runbook lives outside this repo per `AGENTS.md` (no operational hardening notes in-tree). The shape of the runbook:

1. Verify `oauth2_signing_key` has a `PREVIOUS` row newer than 76 days old (the auto-rotation should have run; if it hasn't, investigate `JwkRotationScheduler` health).
2. Verify the `PREVIOUS` row's `retires_at` is in the future.
3. Verify `/interviewme-app/.well-known/jwks.json` returns both `kid`s.
4. Verify a token issued during the previous quarter still validates against the resource server.
5. If all green: nothing to do — auto-rotation handled it.
6. If auto-rotation failed: manual override via `POST /api/admin/oauth2/keys/rotate` (admin-only endpoint, ships in this ADR's implementation).

This runbook lives in 1Password under `InterviewMe / Operations / OAuth2 Key Rotation`. No path in this repo.

---

## Rollout

**Cutover strategy: deploy v1.40.0 with persisted keys from day one.**

Because the v1.40.0 slice is uncommitted, we do not have any in-flight production tokens to preserve. The cleanest path is:

1. Land this ADR's implementation as part of the same release that lands the existing v1.40.0 slice.
2. On first DEV deploy, `JwkBootstrapRunner` seeds the initial `ACTIVE` key.
3. On first PROD deploy, same — but `OAUTH2_JWK_MASTER_KEY_B64` must be set in PROD `.env` first.
4. No "overlap with the in-memory key" period is needed — there is no production token in flight.

Pre-deploy checklist:
- [ ] `openssl rand -base64 32` → set `OAUTH2_JWK_MASTER_KEY_B64` in DEV `.env`
- [ ] Same → PROD `.env`
- [ ] Liquibase migration tested on a fresh DEV DB and on a copy of PROD DB
- [ ] Integration test asserting `JWKSet` survives a Spring context restart (start app, hit `/oauth2/token`, restart app, verify same token still validates and a NEW token has the same `kid` as before the restart)
- [ ] Integration test asserting rotation produces a new `kid` and old tokens still validate during the overlap window

---

## Consequences

### Positive

- **Tokens survive restart.** This was the actual feature request — restart resilience is the unblocker for Phase 9 MCP and any production integration partner.
- **Rotation is automatic and zero-downtime.** Quarterly cadence happens on its own. If we ever need to rotate ad-hoc (suspected compromise, departing engineer with shell access), the manual `POST /api/admin/oauth2/keys/rotate` endpoint flips the active key in seconds with no JVM restart.
- **JWKS endpoint exists.** Future external resource servers (MCP HTTP transport, third-party SDK offline verification, partners doing client-side JWT pre-validation) have a standard discovery point.
- **Forensic trail.** `oauth2_signing_key` retains every key ever used, indexed by `kid`. When we need to answer "was this token signed by us, and which key signed it" six months later, the answer is one query away.
- **Encryption-at-rest is real, not theatrical.** A `pg_dump` of the DB is useless to an attacker without `OAUTH2_JWK_MASTER_KEY_B64` from the host's `.env`. The `.env` is the only single point of failure, and it's the same point of failure we already accept for DB credentials and mail passwords.

### Negative

- **More moving parts.** A new table, a new scheduler, a new envelope-encryption utility. Every one of these is a place where a bug can break auth. Mitigation: integration tests covering rotation, restart survival, missing-master-key failure, corrupted-ciphertext failure.
- **Master key is a critical secret.** Losing `OAUTH2_JWK_MASTER_KEY_B64` (host wipe, accidental `.env` deletion) makes every persisted private key un-decryptable, which means we lose the ability to verify any in-flight token until we generate fresh keys and re-issue. Mitigation: master key backed up to 1Password the same day it's generated; `.env` files backed up via the existing host backup story.
- **`@Scheduled` adds a process-level singleton assumption.** Single-node compose makes this trivially true today. The day we go multi-node, `JwkRotationScheduler` needs `@SchedulerLock` (ShedLock) or moved to a leader-elected flow. Note for Phase-future, not a blocker now.
- **Spring context cold-start does a DB read** before it can issue tokens. A DB outage at boot time prevents the app from accepting any OAuth2 request. This is no worse than the existing dependency on Postgres for users/auth, so the blast radius is unchanged.

### Neutral

- We do **not** change ADR-002's commitment to RS256 or to Spring Authorization Server. This ADR is strictly about where the RSA keys live and how they rotate.
- We do **not** change the JWT TTLs (1h access, 30d refresh). Those are spec-locked and unaffected by key rotation.
- We do **not** add OIDC discovery (`/.well-known/openid-configuration`) in this ADR. Issuer constant is set up so it's a 1-day add when needed.

---

## What this decision does NOT decide

- **OIDC discovery document** (`/.well-known/openid-configuration`). Out of scope. Owner: a future ADR when the first external resource server (MCP HTTP transport, Phase 9) needs it.
- **Refresh-token rotation policy** beyond what ADR-002 already specifies (30d TTL, rotating). Refresh tokens are JWT-signed by the same key and benefit from this ADR's rotation, but their own rotation cadence is a separate decision.
- **Master key rotation procedure.** AES-256-GCM master key (`OAUTH2_JWK_MASTER_KEY_B64`) is treated as a fixed-for-the-life-of-the-install secret. If it ever needs to rotate (host compromise), that's a separate runbook involving re-encrypting every `oauth2_signing_key` row — not a quarterly thing.
- **Multi-node rotation locking.** When PROD becomes multi-node, `JwkRotationScheduler` needs ShedLock or equivalent leader election. Out of scope until that day.
- **Move to managed secrets (Vault / KMS).** Explicitly deferred until either (a) a 5k-seat enterprise customer's security review demands it, or (b) we go multi-region. Whichever comes first triggers a successor ADR.
- **Cross-environment key sharing.** DEV and PROD have separate keys. Never share. This ADR codifies that by environment-scoped `oauth2_signing_key` tables (separate DBs per environment already enforce this) but doesn't write a runbook for "what if a developer needs to verify a PROD token locally" — answer: don't, ever.
- **Public key pinning by SDK clients.** Whether the published TS/Python/Java SDKs (Phase 8) pin the JWKS or fetch fresh on every verification is an SDK design decision, not a server-side one.

---

## Validation plan

How we'll know within 8 weeks whether this was the right call:

1. **By week 1:** Integration test `OAuth2KeyRotationIntegrationTest` is green. Test flow: boot app → issue token T1 → trigger manual rotation → issue token T2 → verify T1 still validates (within overlap) and T2 has different `kid` → fast-forward `retires_at` → verify T1 fails with `invalid_signature`.
2. **By week 2:** First scheduled rotation in DEV happens silently. No alerts, no token failures, no on-call page.
3. **By week 4:** Container restart on DEV does not invalidate any in-flight token. Verified by issuing a token, `docker compose restart`, then validating against `/api/public/v1/jobs`.
4. **By week 8:** PROD has rotated zero times (still in first quarter) but `oauth2_signing_key` has exactly one `ACTIVE` row, zero `PREVIOUS`, age of the active row matches deploy date.
5. **Failure signal:** any of (a) `JwkRotationScheduler` log error not auto-resolved, (b) a partner integration reports `invalid_signature` errors after a deploy, (c) `oauth2_signing_key` row count grows beyond expected (rotation creating duplicates).

---

## Reversal cost

**1 sprint.**

If Option C proves too complex or buggy, falling back to Option A (file-mounted PEMs) is a mechanical migration:
1. Read all rows from `oauth2_signing_key`, decrypt privates with `OAUTH2_JWK_MASTER_KEY_B64`, write to `/run/secrets/jwk/active.pem` + `previous.pem` on the host.
2. Replace `DatabaseJwkSource` with a `FileSystemJwkSource` that reads those paths.
3. Drop `JwkRotationScheduler` and replace with a documented manual quarterly procedure.
4. Leave `oauth2_signing_key` table in place — unused but harmless.

The existing 14-day overlap window means we can do the migration with both loaders running in parallel for a release: tokens issued during the migration window remain valid no matter which loader signed them.

---

## References

- `specs/015-public-apis-oauth2/spec.md` §"Token Issuance" and §"Token claims (RS256 JWT)".
- `specs/015-public-apis-oauth2/adr-002-public-api-oauth2.md` §1 ("OAuth2 server: Spring Authorization Server in-app") — committed to env-backed JWK with quarterly rotation; this ADR refines that to DB-persisted with quarterly rotation.
- `docs/OAUTH2_PUBLIC_API_MCP_FOLLOWUP_ROADMAP.md` Phase 2 — the goal statement this ADR closes.
- `sboot/src/main/java/com/interviewme/config/OAuth2JwtConfig.java` — the in-memory implementation this ADR replaces.
- `sboot/src/main/java/com/interviewme/config/SecurityConfig.java` — the filter chain that gains the `/.well-known/**` permitAll.
- `AGENTS.md` "Security" section — the leak-precedent that argues against putting PEM blocks in `.env`.
- `CLAUDE.md` (workspace) — single-node Docker Compose deployment, `.env` secret pattern.
- `.specify/memory/liquibase-guidelines.md` — migration contract.
- RFC 7517 (JSON Web Key), RFC 7518 §6 (JWK formats for RSA), RFC 7519 (JWT), RFC 8414 (OAuth 2.0 Authorization Server Metadata — informs `iss` constant).
- NIST SP 800-38D (AES-GCM authenticated encryption — the construction we use for envelope-encrypting the private key column).
- OAuth 2.0 Security Best Current Practice (draft-ietf-oauth-security-topics) §2.6 (key rotation).
