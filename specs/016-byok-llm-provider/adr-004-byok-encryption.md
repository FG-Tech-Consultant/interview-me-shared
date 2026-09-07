# ADR-004: Encrypt BYOK API keys at rest with a separate AES-256-GCM master key, reusing `KeyEnvelopeService`

**Spec:** specs/016-byok-llm-provider/spec.md
**Status:** Proposed
**Decision date:** 2026-05-06
**Deciders:** Architect agent + Fernando
**Related:** ADR-003 (`specs/015-public-apis-oauth2/adr-003-jwk-rotation.md`) — established the AES-256-GCM envelope pattern for OAuth2 RSA private keys; ADR-002 (locked Spring Authorization Server + RS256). This ADR refines the encryption-at-rest pattern for a second, distinct domain (per-user BYOK provider keys).

---

## Context

Spec 016 introduces "Bring Your Own Key" (BYOK): per-user storage of an LLM provider API key (OpenAI, Claude, Gemini, custom OpenAI-compatible). The plaintext key arrives via the AI Settings form (`PUT /api/v1/ai-settings/byok/me`), is stored in `user_llm_config.encrypted_api_key`, and is decrypted only inside `LlmRouterService.completeForUser(...)` for the duration of one outbound HTTP call to the user's provider.

We already shipped `backend/src/main/java/com/interviewme/security/jwk/KeyEnvelopeService.java` in Wave 22 (per ADR-003) for OAuth2 JWK private-key envelope encryption. It implements AES-256-GCM with:
- 32-byte master key from `OAUTH2_JWK_MASTER_KEY_B64` (base64 in `.env`)
- 12-byte random IV per row
- 16-byte GCM auth tag (concatenated with ciphertext by the JCE provider)
- Optional AAD binding the row to its `kid` (or in BYOK's case, to its `userId`)

The question this ADR resolves: **does BYOK reuse the same master key, the same instance, and the same `OAUTH2_JWK_MASTER_KEY_B64` env var? Or does BYOK get its own master key and its own `KeyEnvelopeService` instance?**

Three forces apply:

1. **Blast radius.** A leaked master key currently compromises only OAuth2 RSA signing keys. Adding BYOK to the same key means one leak → both surfaces compromised. JWK keys are equivalents to "platform's signing identity"; BYOK keys are "every user's third-party API access tokens." These are different threat models with different incident-response runbooks.

2. **Code reuse.** `KeyEnvelopeService` is mature, audited, and already in the repo. Writing a parallel `ByokEnvelopeService` would duplicate ~80 LOC of crypto code — a known anti-pattern for security-critical code. Two slightly-different implementations is worse than one well-tested one.

3. **Operational simplicity.** Each new env var is one more thing to provision per environment, back up to 1Password, and document in deploy runbooks. Two master keys = roughly 2x the operational ceremony for key management. Single key = simpler ops but worse blast radius.

These tradeoffs do not all point the same way. We have to pick.

---

## Constraints (immovable)

- **Encryption at rest is non-negotiable** (constitution Principle 7 — credential management; spec 016 AC-1).
- **AES-256-GCM is the locked algorithm** (ADR-003 picked it; using a different one in BYOK creates two crypto implementations to audit). NIST SP 800-38D applies.
- **`.env` is the only secret-injection mechanism on the deploy host** (per `CLAUDE.md`). No Vault, no KMS, no AWS Secrets Manager in scope.
- **Master keys never get committed**, never logged, never echoed in `docker compose config` output (lessons from the `SECURITY-HARDENING-PLAN.md` precedent in `AGENTS.md`).
- **Multi-tenant defense in depth holds** — AAD must bind each BYOK ciphertext to its `userId` so a compromised DBA cannot swap rows across users (same pattern KeyEnvelopeService docs).
- **Backwards compatible refactor.** The current `KeyEnvelopeService` is in production for OAuth2 JWK. We cannot change its constructor signature, public methods, or behavior in a way that breaks the existing JWK loading path.
- **No new container.** ADR-002 locked "one auth substrate, one container." This ADR cannot add a sidecar.

---

## Options Considered

### Option A — Single master key, single `KeyEnvelopeService` instance

**Summary.** Reuse `OAUTH2_JWK_MASTER_KEY_B64` as the encryption key for BOTH OAuth2 JWK private keys AND BYOK user API keys. The existing `@Service KeyEnvelopeService` is auto-injected by Spring into both consumers (`OAuth2JwtConfig` for JWK; new `UserLlmConfigService` for BYOK). AAD differentiates the domain: JWK uses `aad = kid.getBytes()`, BYOK uses `aad = ("byok:" + userId).getBytes()`.

**Pros:**
- **Zero new env vars.** Operations team has nothing new to manage.
- **One instance, one bean, one place to audit.**
- **Simplest deploy story.** Key generation runbook: "generate `OAUTH2_JWK_MASTER_KEY_B64` once per env, done."
- **AAD prefix discipline already enforces row-domain binding** — a JWK row's ciphertext cannot be unwrapped as a BYOK row because the AAD won't match.

**Cons:**
- **Single point of compromise.** If the master key leaks (host compromise, `.env` accidentally pasted into a chat, errant `docker compose config` redirected to a log file), an attacker decrypts BOTH every JWK private key (lets them sign tokens for any tenant) AND every user's third-party LLM API key (lets them charge OpenAI/Claude/Gemini bills to every BYOK user, and read their LLM conversation logs at the provider). Two surfaces, one key, one breach.
- **Different rotation cadences become coupled.** ADR-003 commits OAuth2 JWK master key to "fixed for the life of the install, only rotates on host compromise." If BYOK demand emerges later for proactive rotation (e.g. quarterly per a security audit), we cannot rotate one without disturbing the other. Rotating a shared key requires re-encrypting EVERY row in BOTH `oauth2_signing_key` AND `user_llm_config` in one coordinated operation — higher-risk migration.
- **Different incident response.** A compromise of the JWK material is one incident shape (revoke all OAuth2 tokens, re-issue keys, force re-login of every integration). A compromise of BYOK material is a different incident shape (notify every BYOK user that their provider key may be compromised, ask them to rotate at the provider, never trust the stored key again). With one master key, these incidents become joint — every JWK incident triggers a BYOK incident response and vice versa, dramatically widening the blast radius of any single failure.
- **Violates the security principle of "limit each secret's scope to one purpose."** This is a NIST SP 800-57 §5.2 principle: "Use unique cryptographic keys per purpose." Reuse expands the consequences of compromise.

**Reversal cost:** 1 sprint. Generate a second key, write a one-shot migration that re-encrypts BYOK rows under the new key, deploy.

### Option B — Two master keys, two `KeyEnvelopeService` beans (RECOMMENDED)

**Summary.** Refactor `KeyEnvelopeService` to be a generic encryption service whose master key is supplied at construction time (rather than read directly via `@Value` inside the class). Define TWO `@Bean` instances:

```java
// New: src/main/java/com/interviewme/security/jwk/KeyEnvelopeConfig.java
@Configuration
public class KeyEnvelopeConfig {

    @Bean("oauth2KeyEnvelopeService")  // existing default name preserved
    @Primary
    public KeyEnvelopeService oauth2KeyEnvelopeService(
            @Value("${OAUTH2_JWK_MASTER_KEY_B64:}") String key) {
        return new KeyEnvelopeService(key, "OAUTH2_JWK_MASTER_KEY_B64");
    }

    @Bean("byokKeyEnvelopeService")
    public KeyEnvelopeService byokKeyEnvelopeService(
            @Value("${LLM_BYOK_MASTER_KEY_B64:}") String key) {
        return new KeyEnvelopeService(key, "LLM_BYOK_MASTER_KEY_B64");
    }
}
```

Refactor `KeyEnvelopeService`:
- Drop the `@Service` annotation (now beans are declared in `KeyEnvelopeConfig`).
- Constructor takes `(String masterKeyBase64, String envVarNameForErrorMessage)` — the env var name is only used in the `IllegalStateException` thrown when validation fails so error messages name the right variable.
- All other methods (`wrap`, `unwrap`, `Envelope` record) unchanged.

Existing JWK consumers (`OAuth2JwtConfig`, etc.) continue to inject `KeyEnvelopeService` — they get the `@Primary oauth2KeyEnvelopeService`. New BYOK consumer (`UserLlmConfigService`) injects with explicit qualifier:

```java
public UserLlmConfigService(
        UserLlmConfigRepository repo,
        @Qualifier("byokKeyEnvelopeService") KeyEnvelopeService envelope) {
    ...
}
```

Both beans implement the same class — same audited code, same AES-GCM construction, same IV generation, same AAD support — but operate on independently-rotated keys.

AAD differentiation is preserved as defense-in-depth: JWK uses `kid`, BYOK uses `"byok:"+userId`. So even within a single bean's domain, a row swap fails. Even if (hypothetically) the same key were used, AAD would still block the attack — but that's belt-and-suspenders, not the primary defense here.

**Pros:**
- **Independent blast radius.** Compromise of `LLM_BYOK_MASTER_KEY_B64` exposes user provider keys but does NOT compromise OAuth2 JWK signing — attacker can read users' third-party LLM keys but cannot forge platform-issued OAuth2 tokens. Conversely, compromise of `OAUTH2_JWK_MASTER_KEY_B64` lets them forge tokens but does NOT expose user keys. Each incident is contained to its own surface. This matches the threat-modeling principle of "limit each key's reach to its purpose" (NIST SP 800-57 §5.2).
- **Independent rotation.** If we ever need to rotate one (e.g., a departing engineer with shell access), we re-encrypt only that domain's rows — half the migration risk and half the migration time vs. Option A.
- **Single audited crypto codebase.** `KeyEnvelopeService` class itself is unchanged in behavior — same `wrap`/`unwrap`, same IV size, same auth tag, same AAD discipline. We don't duplicate crypto code; we just instantiate the class twice with different keys. This avoids the "two slightly-different implementations" anti-pattern.
- **Better error messages.** Each bean fails fast at startup with the correct env-var-name in the exception message ("`LLM_BYOK_MASTER_KEY_B64` is required" vs. "`OAUTH2_JWK_MASTER_KEY_B64` is required"). Operators don't have to guess which one to set.
- **Future-proof.** When/if a third domain needs envelope encryption (e.g., user-uploaded LinkedIn cookies for the inbox assistant — a future feature once it goes beyond draft-only), we already have the pattern: add a third `@Bean` and a third env var. Each new domain = independent key.
- **The constructor refactor is small** (~10 LOC change in `KeyEnvelopeService.java`) and zero-behavior-change for the existing OAuth2 JWK path. Unit tests for `KeyEnvelopeService` continue to pass against the existing test fixtures.

**Cons:**
- **One additional env var to provision per environment.** DEV `.env` and PROD `.env` each gain `LLM_BYOK_MASTER_KEY_B64`. Each needs its own `openssl rand -base64 32` generation, 1Password backup, and `.env.example` placeholder. Operationally this is one extra `openssl` command per environment at install time — measured in seconds.
- **One additional secret to manage long-term.** 1Password vault gains one more entry. Same shape as the existing `OAUTH2_JWK_MASTER_KEY_B64` entry — copy-paste of the same procedure.
- **Slightly more code** (~30 LOC for `KeyEnvelopeConfig.java` + `@Qualifier` annotations on consumers) than Option A.
- **Two restart-failure modes at boot.** Missing/invalid `OAUTH2_JWK_MASTER_KEY_B64` fails the OAuth2 JWK source. Missing/invalid `LLM_BYOK_MASTER_KEY_B64` fails the BYOK service. Both must be set for full app startup. Not an actual problem for our deploy (both should always be set), but two chances to fat-finger an `.env` entry instead of one.

**Reversal cost:** 1 sprint. Drop the second bean, point BYOK at the JWK key, run a one-shot migration to re-encrypt BYOK rows under the JWK key. Reversible if Option A turns out to be operationally simpler in practice.

### Option C — One key, one instance, but with KEK/DEK per-row derivation

**Summary.** Use a single master key `MASTER_KEY` as a KEK (Key Encryption Key). For each row that needs encryption, derive a per-row DEK (Data Encryption Key) via HKDF over `(MASTER_KEY, domain_label, row_id)`. Store the row's DEK encrypted with KEK alongside the ciphertext, and the actual data ciphertext encrypted with DEK.

**Pros:**
- **Per-row key isolation.** Even within a single domain (say, BYOK), each user's row has a distinct DEK. Compromise of one user's row does not affect others.
- **Standard pattern in payment / health-tech systems.**

**Cons:**
- **Significant complexity.** Two layers of encryption per row, HKDF derivation logic, additional schema columns for the wrapped DEK, more places where a bug could break the chain.
- **The threat we're guarding against is master-key compromise.** If `MASTER_KEY` leaks, KEK/DEK doesn't help — attacker derives every DEK and decrypts every row. KEK/DEK protects against partial leaks (e.g., one row's ciphertext leaking) — a threat shape we don't actually face here (the DB is one box, not row-scoped leakable).
- **Overkill for v1.42.0 scale.** This pattern earns its complexity at the millions-of-rows / regulated-vertical scale, not at "Fernando + a few users." Premature optimization.
- **Conflicts with constitution Principle 1 (Simplicity First).**
- **Reversal cost:** 1 quarter — once shipped, removing the KEK/DEK indirection requires re-encrypting every row.

### Option D — KMS / external HSM (AWS KMS, HashiCorp Vault Transit)

**Summary.** Move encryption out of the JVM entirely. Each `wrap`/`unwrap` call becomes a network round-trip to an external KMS that holds the master key.

**Pros:**
- Industry standard for regulated workloads.
- Master key never enters JVM memory — true "zero-knowledge" of the platform code.

**Cons (decisive for v1.42.0):**
- **No KMS in our deploy.** Same constraint that ruled out Vault for ADR-003 Option D. Adding one is a multi-week ops project, not a v1.42.0 feature.
- **Latency cost** per encryption/decryption (~5-50ms per KMS call) — measurable on every BYOK chat call.
- **Cost.** AWS KMS at our scale is ~$1/mo + $0.03/10k requests; trivial in absolute terms but adds a vendor relationship for security review.
- **Same YAGNI argument as ADR-003.** The day we have a regulated customer or multi-region deployment, KMS becomes worth it. Today it's overkill.
- **Reversal cost:** 1 quarter+.

### Option scoring

| Criterion (weight) | A: 1 key | B: 2 keys (rec) | C: KEK/DEK | D: KMS |
|---|---|---|---|---|
| Blast radius isolation (3) | 5 | 1 | 1 | 1 |
| Ops burden (2) | 1 | 2 | 4 | 5 |
| Code complexity (2) | 1 | 2 | 4 | 4 |
| Independent rotation (2) | 5 | 1 | 1 | 1 |
| Time-to-ship (2) | 1 | 1 | 4 | 5 |
| Adheres to NIST SP 800-57 §5.2 (2) | 4 | 1 | 1 | 1 |
| **Weighted total (lower = better)** | **38** | **15** | **27** | **34** |

Lower is better. Option B wins decisively on blast radius isolation and rotation independence at a small additional cost in env-var management.

---

## Decision

**We pick Option B: refactor `KeyEnvelopeService` to be a non-self-instantiating `@Configuration`-managed bean class, declare TWO instances — `oauth2KeyEnvelopeService` (existing, `@Primary`) and `byokKeyEnvelopeService` (new) — each backed by a distinct env-var-supplied master key (`OAUTH2_JWK_MASTER_KEY_B64` and `LLM_BYOK_MASTER_KEY_B64` respectively).**

The dominant criterion is **blast radius isolation**. JWK signing keys and BYOK provider keys have different threat models, different incident-response runbooks, and benefit from different rotation cadences (JWK rotates on compromise only; BYOK could grow a quarterly rotation policy if a security audit demands it). Sharing one master key collapses these into a joint failure mode for a one-time saving of one env var per environment. That trade isn't worth it.

The implementation cost is small because `KeyEnvelopeService` is already production-shaped — we're not writing crypto, we're parameterizing the source of the master key. The refactor preserves all existing OAuth2 JWK behavior (zero risk to the running auth surface) and makes BYOK encryption a 1-line `@Qualifier` injection.

---

## Implementation Outline

### Step 1 — Refactor `KeyEnvelopeService` constructor (small, behavior-preserving)

`backend/src/main/java/com/interviewme/security/jwk/KeyEnvelopeService.java`:
- Remove `@Service` annotation (beans now defined in `KeyEnvelopeConfig`).
- Remove `@Value("${OAUTH2_JWK_MASTER_KEY_B64:}")` from constructor.
- New constructor signature: `public KeyEnvelopeService(String masterKeyBase64, String envVarLabel)`.
- The `envVarLabel` arg is only used in the `IllegalStateException` messages thrown by `init()`. Existing tests that pass a known-good or known-bad base64 key keep working with a stub label like `"TEST_KEY"`.

### Step 2 — New `KeyEnvelopeConfig` bean wiring

`backend/src/main/java/com/interviewme/security/jwk/KeyEnvelopeConfig.java`:

```java
@Configuration
public class KeyEnvelopeConfig {

    @Bean("oauth2KeyEnvelopeService")
    @Primary
    public KeyEnvelopeService oauth2KeyEnvelopeService(
            @Value("${OAUTH2_JWK_MASTER_KEY_B64:}") String key) {
        return new KeyEnvelopeService(key, "OAUTH2_JWK_MASTER_KEY_B64");
    }

    @Bean("byokKeyEnvelopeService")
    public KeyEnvelopeService byokKeyEnvelopeService(
            @Value("${LLM_BYOK_MASTER_KEY_B64:}") String key) {
        return new KeyEnvelopeService(key, "LLM_BYOK_MASTER_KEY_B64");
    }
}
```

`@Primary` on `oauth2KeyEnvelopeService` keeps existing OAuth2 JWK code working without code changes — every site that currently injects `KeyEnvelopeService` without a qualifier gets the OAuth2 instance.

### Step 3 — BYOK consumer wires with `@Qualifier`

`backend/src/main/java/com/interviewme/byok/service/UserLlmConfigService.java`:

```java
@Service
public class UserLlmConfigService {
    private final UserLlmConfigRepository repo;
    private final KeyEnvelopeService envelope;

    public UserLlmConfigService(
            UserLlmConfigRepository repo,
            @Qualifier("byokKeyEnvelopeService") KeyEnvelopeService envelope) {
        this.repo = repo;
        this.envelope = envelope;
    }

    @Transactional
    public void save(Long userId, Long tenantId, String provider, String model, String apiKey) {
        byte[] aad = ("byok:" + userId).getBytes(StandardCharsets.UTF_8);
        Envelope env = envelope.wrap(apiKey.getBytes(StandardCharsets.UTF_8), aad);
        // upsert into user_llm_config with env.ciphertext, env.iv
    }

    @Transactional(readOnly = true)
    public Optional<DecryptedConfig> resolveForCall(Long userId) {
        return repo.findByUserId(userId).map(row -> {
            byte[] aad = ("byok:" + userId).getBytes(StandardCharsets.UTF_8);
            byte[] plaintext = envelope.unwrap(row.getEncryptedApiKey(), row.getEncryptionIv(), aad);
            return new DecryptedConfig(row.getProvider(), row.getModel(), row.getCustomBaseUrl(),
                                       new String(plaintext, StandardCharsets.UTF_8));
        });
    }
}
```

### Step 4 — Schema (Liquibase changeset)

`sboot/src/main/resources/db/changelog/yyyyMMddHHmmss-add-user-llm-config.xml` (timestamp at write time):

```xml
<createTable tableName="user_llm_config">
    <column name="id" type="BIGSERIAL">
        <constraints primaryKey="true" nullable="false"/>
    </column>
    <column name="user_id" type="BIGINT">
        <constraints nullable="false" unique="true"
                     foreignKeyName="fk_user_llm_config_user"
                     referencedTableName="users" referencedColumnNames="id"
                     deleteCascade="true"/>
    </column>
    <column name="tenant_id" type="BIGINT">
        <constraints nullable="false"/>
    </column>
    <column name="provider" type="VARCHAR(32)">
        <constraints nullable="false"/>
    </column>
    <column name="model" type="VARCHAR(128)">
        <constraints nullable="false"/>
    </column>
    <column name="custom_base_url" type="VARCHAR(512)"/>
    <column name="encrypted_api_key" type="BYTEA">
        <constraints nullable="false"/>
    </column>
    <column name="encryption_iv" type="BYTEA">
        <constraints nullable="false"/>
    </column>
    <column name="last_test_status" type="VARCHAR(8)"/>
    <column name="last_test_at" type="TIMESTAMPTZ"/>
    <column name="last_test_error" type="VARCHAR(64)"/>
    <column name="created_at" type="TIMESTAMPTZ" defaultValueComputed="NOW()">
        <constraints nullable="false"/>
    </column>
    <column name="updated_at" type="TIMESTAMPTZ" defaultValueComputed="NOW()">
        <constraints nullable="false"/>
    </column>
</createTable>

<createIndex tableName="user_llm_config" indexName="idx_user_llm_config_tenant_id">
    <column name="tenant_id"/>
</createIndex>

<rollback>
    <dropTable tableName="user_llm_config"/>
</rollback>
```

The `tenant_id` denormalization is per spec 016 §"Constitution Compliance" — every tenant-owned entity needs `tenant_id` even when reachable via `user_id`, both for query speed and for the audit story.

### Step 5 — Encryption boundary discipline

The plaintext API key MUST cross only these surfaces:
1. **Inbound HTTP body** of `PUT /api/v1/ai-settings/byok/me` (TLS-protected) and `POST /api/v1/ai-settings/byok/test` (TLS-protected).
2. **In-memory `String`** in `UserLlmConfigService.save(...)` and `UserLlmConfigService.test(...)` — for the duration of the method only. `String` is not zero-able in Java; we accept this as an unfixable JVM limitation (industry standard accepts it).
3. **Envelope-encrypted bytes** in `user_llm_config.encrypted_api_key` — never logged.
4. **In-memory `String`** in `LlmRouterService.completeForUser(...)` for the duration of one outbound HTTP call.
5. **Outbound `Authorization: Bearer <key>` header** to the user's provider (TLS-protected).

The plaintext MUST NEVER touch:
- Application logs (`@Slf4j` calls — use redaction)
- Audit trail rows (`ChatMessage`, visitor logs)
- API responses
- Stack traces (catch and rewrap exceptions thrown by the provider HTTP client to scrub any echoed body)
- `toString()` output of any DTO carrying it (use `@JsonIgnore` on `apiKey` field's accessor; override `toString()` to omit it)

A small integration test asserts that pasting a known-shape API key (say `sk-test-INTEGRATION-MARKER-xyz`) into the test endpoint and capturing all log output during the call results in zero occurrences of the marker substring.

### Step 6 — Env var provisioning

Add to `interview-me-prj/.env` (gitignored, NOT committed) and `interview-me-prj/others/docker/.env`:

```
LLM_BYOK_MASTER_KEY_B64=<output of: openssl rand -base64 32>
```

Add to `.env.example` (committed, with placeholder):

```
LLM_BYOK_MASTER_KEY_B64=  # Generate with: openssl rand -base64 32 — distinct from OAUTH2_JWK_MASTER_KEY_B64
```

Both DEV and PROD environments need their own (distinct) values. **Do NOT share the value across environments** — same rule as `OAUTH2_JWK_MASTER_KEY_B64`.

Backup procedure: same day the value is generated, store in 1Password under `InterviewMe / Operations / BYOK Master Key (DEV)` and `... (PROD)`. This is the only out-of-tree backup.

### Step 7 — Bootstrap failure mode

If `LLM_BYOK_MASTER_KEY_B64` is missing or malformed at app startup, the `byokKeyEnvelopeService` bean's `init()` throws `IllegalStateException` and the Spring context fails to load — same fail-fast behavior the existing OAuth2 path has. This is intentional. We don't want a soft-fallback where BYOK silently uses an in-memory random key (would mean every restart invalidates every saved BYOK key, same problem ADR-003 fixed for JWKs).

The error message names the missing variable explicitly so the operator knows what to fix:

```
LLM_BYOK_MASTER_KEY_B64 environment variable is required.
Generate with: openssl rand -base64 32
```

### Step 8 — Tests

`backend/src/test/java/com/interviewme/byok/ByokEncryptionIntegrationTest.java`:
- Save BYOK with key `K1` for user 17 (tenant A) → assert DB row has `encrypted_api_key != utf8(K1)`, IV is 12 bytes.
- Decrypt via `resolveForCall(17)` → assert plaintext == K1.
- Attempt to decrypt user 17's row using AAD `"byok:18"` (wrong user) → assert `IllegalStateException` (auth tag mismatch).
- Boot with missing `LLM_BYOK_MASTER_KEY_B64` → assert Spring context fails to start.
- Boot with malformed (non-base64) `LLM_BYOK_MASTER_KEY_B64` → same.
- Boot with wrong-length (16 bytes instead of 32) `LLM_BYOK_MASTER_KEY_B64` → same.
- Sanity: save BYOK, restart Spring context (with same env var), decrypt → still works (no in-memory state assumption).
- Cross-key test: configure `LLM_BYOK_MASTER_KEY_B64 != OAUTH2_JWK_MASTER_KEY_B64`, encrypt a BYOK row, attempt to decrypt as if the OAuth2 key were the BYOK key → `IllegalStateException`. Proves the keys are independent.

### Step 9 — Logging / log-redaction enforcement

Add to `application.yml` for the `byok` package:

```yaml
logging:
  level:
    com.interviewme.byok: DEBUG  # default — verbose enough to diagnose issues
```

In `UserLlmConfigController` request-logging interceptor (or via custom `RequestLoggingFilter`), redact JSON paths `$.apiKey` from the structured log body. Test asserts that a request body `{"provider":"openai","model":"gpt-4o-mini","apiKey":"sk-LEAK-MARKER-xyz"}` produces a log line where `LEAK-MARKER` does NOT appear.

---

## Consequences

### Positive

- **Independent blast radius.** A compromise of `LLM_BYOK_MASTER_KEY_B64` does not compromise OAuth2 JWK signing material, and vice versa. Two incidents instead of one joint super-incident.
- **Independent rotation cadence.** Each domain can rotate on its own schedule when the policy emerges. Out of scope for v1.42.0, but the architecture supports it without further refactor.
- **Single audited crypto codebase.** `KeyEnvelopeService` class itself has one implementation — no risk of two slightly-different crypto routines drifting. Both beans benefit from any future hardening of the class.
- **Clear failure modes.** Each bean fails fast at startup with a precise error message naming the right env var.
- **Extensible.** Adding a third encryption domain in the future (e.g., LinkedIn cookies) is a `@Bean` + env-var pattern repeat; cost is bounded.
- **`@Primary` keeps backwards compatibility.** Every existing call site that injects `KeyEnvelopeService` without a qualifier continues to work — no migration needed for the OAuth2 JWK path.

### Negative

- **One additional env var to manage** per environment. Documented in deploy runbook + `.env.example`. Backed up to 1Password once at install time.
- **One additional ~30 LOC `@Configuration` class** plus `@Qualifier` annotations on BYOK consumers. Marginal complexity.
- **Two boot-time failure modes** (missing OAUTH2 key vs. missing BYOK key). An operator misconfiguring `.env` has two chances to fail instead of one. Mitigated by precise error messages.
- **The refactored `KeyEnvelopeService` constructor is no longer self-contained** — it depends on the calling `@Configuration` to supply the master key. Slightly less obvious than the current "one annotation, one service, done" shape. Mitigated by the explicit `@Configuration` class being right next to `KeyEnvelopeService.java` in the same package.

### Neutral

- We do **not** change the AES-256-GCM construction (12-byte IV, 16-byte tag, AAD support) — it stays identical to ADR-003.
- We do **not** change the OAuth2 JWK encryption path's behavior — only the bean wiring changes (now declared in `@Configuration` instead of via `@Service` self-annotation).
- We do **not** introduce key derivation (KEK/DEK pattern from Option C). Single master key per domain is sufficient at our scale.

---

## What This Decision Does NOT Decide

- **UI layout of the BYOK form** in AI Settings. That's spec 016 §"Surface Area" + design review with Fernando.
- **Provider catalog scope.** Whether v1 ships 4 providers or 2 — open question 2 in spec 016.
- **Per-call BYOK rate limiting.** Whether platform-side throttles BYOK calls (e.g., to prevent abuse) — explicitly out of scope per spec 016 risks R-6.
- **BYOK config visibility to platform admin.** Whether `/api/admin/byok` exists for support diagnostics — open question 5 in spec 016.
- **Master-key rotation procedure** (re-encrypting every BYOK row under a new master key). Phase 2 work, only triggered by host compromise. Same shape as the OAuth2 master key rotation pattern hinted at in ADR-003 §"What this decision does NOT decide."
- **BYOK at the tenant/company level** (shared key for all users in a company). Out of scope for v1; would need a different table layout (`tenant_llm_config` with tenant FK), separate ADR.
- **Per-row DEK derivation** (Option C). Deferred to "if we ever need multi-tenant-grade key isolation per row." Today, AAD binding is sufficient.
- **External KMS migration** (Option D). Deferred until a regulated customer's security review demands it, same trigger as ADR-003's KMS-deferral.
- **Audit log table for BYOK key access.** Spec 016 ships audit-tagging on `ChatMessage` (`llm_source`); whether to log every `unwrap` call to a separate forensic table is not in v1 scope.
- **Streaming responses** for BYOK providers that support SSE. Out of scope per spec 016.

---

## Validation Plan

How we know within 4 weeks whether this was the right call:

1. **By week 1:** Integration test `ByokEncryptionIntegrationTest` is green. All eight test cases (encrypt, decrypt, AAD-mismatch, missing-env-var, malformed-env-var, wrong-length-env-var, restart-survival, cross-key-isolation) pass on every CI build.
2. **By week 1:** Spring context boots successfully on DEV with both env vars set. Boot fails cleanly with a named error message when either is missing — verified by deliberate `.env` edits.
3. **By week 2:** First 5+ users have saved BYOK configs. Their `chat_message.llm_source = 'BYOK_USER'` rows appear in audit. No coin debits attributable to those users in the same window.
4. **By week 4:** Zero incidents involving accidental log leakage of plaintext keys. Zero incidents involving cross-user decryption (AAD binding holds in production).
5. **Failure signals:** (a) any plaintext-key substring appearing in centralized log search, (b) `IllegalStateException("Unable to unwrap...")` exception count > 0 on the BYOK domain (indicates AAD-mismatch attempts or master-key-mismatch — needs immediate triage), (c) operator confusion about which env var to set (signals the error-message naming isn't clear enough).

---

## Reversal Cost

**1 sprint.**

If running two master keys turns out to be operationally painful (e.g., two `.env` editing flows, two 1Password entries to maintain), reverting to Option A involves:

1. Generate a one-shot migration tool that, given `LLM_BYOK_MASTER_KEY_B64` and `OAUTH2_JWK_MASTER_KEY_B64`, decrypts every `user_llm_config.encrypted_api_key`, re-encrypts under `OAUTH2_JWK_MASTER_KEY_B64`, writes back to the row with new IV.
2. Update `KeyEnvelopeConfig` to remove the `byokKeyEnvelopeService` bean.
3. Update `UserLlmConfigService` to drop the `@Qualifier` and inject the default (now sole) `KeyEnvelopeService`.
4. Update `.env.example` to drop `LLM_BYOK_MASTER_KEY_B64`.
5. Wipe the `LLM_BYOK_MASTER_KEY_B64` value from `.env` and 1Password.

Migration tool runs once per environment in a maintenance window. No data loss, no token invalidation.

The reverse direction (going from one key to two) is harder if BYOK rows already exist under the JWK key — would need a re-encryption tool. So shipping with two keys from day one is the cheaper-to-reverse choice.

---

## References

- `specs/016-byok-llm-provider/spec.md` §"Constitution Compliance" + AC-1 (encrypted persistence) + Risks R-1, R-2, R-7.
- `specs/015-public-apis-oauth2/adr-003-jwk-rotation.md` — established the AES-256-GCM envelope pattern, the master-key-from-env pattern, and the AAD-binding-per-row defense. This ADR refines it for a second domain.
- `backend/src/main/java/com/interviewme/security/jwk/KeyEnvelopeService.java` — the existing class to refactor.
- `.specify/memory/constitution.md` — Principle 1 (Simplicity First), Principle 7 (Security, Privacy, Credential Management).
- `AGENTS.md` (`src/`) — Hard rules > Security: never commit secrets, IPs, or operational hardening notes.
- `CLAUDE.md` (workspace) — `.env` is the secret-injection mechanism; no Vault, no KMS in scope.
- `.specify/memory/liquibase-guidelines.md` — migration contract (timestamp naming, rollback, master changelog).
- NIST SP 800-38D — AES-GCM authenticated encryption (the construction we use).
- NIST SP 800-57 §5.2 — "Use unique cryptographic keys per purpose" (the principle that decisively flips this from Option A to Option B).
- RFC 5869 (HKDF) — referenced only in Option C analysis (rejected).
- `frontend/src/pages/SettingsPage.tsx` lines 247-330 — the existing AI Settings UI that gains the BYOK form.
