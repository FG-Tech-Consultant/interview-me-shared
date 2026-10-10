# ai-parity — behaviour-parity harness

This harness answers one question about a refactor of the AI request path (spec 053:
`main`, `impl/langchain4j`, `impl/spring-ai`):

> Does this build behave **exactly** like the reference build?

"Exactly" means the same prompts and messages sent to the model, the same parameters,
the same embedding inputs, the same API responses (status codes, degraded bodies), the
same rows persisted (chat messages, `llm_usage_event`, `rag_audit_record`, billing, …).
Unit tests cannot show that; this harness drives the real application and records
everything that crosses the model boundary.

The reference ("baseline") is commit `c40dbcf` — the code before spec 053.

## How it works

```
                    ┌──────────────── stack.sh up <checkout> ───────────────────────┐
 scenario.py ──►  nginx :18181 /interviewme-app/*  ──►  java -jar <checkout jar> :18180
 e2e.sh / eval.sh   (prefix stripped, like the edge)          │          │
                                                              │          └──► pgvector :55432 (tmpfs, throwaway)
                                                              ▼
                                         record_proxy.py :13457
                                           /v1/chat/completions ── stub (canned) | forward ──► claude-proxy :3457
                                           /api/embed (ollama)  ── cached ──► ollama :11434
                                           every request body ──► payloads.raw.jsonl (tagged with the scenario step)
```

* **Recording proxy** (`record_proxy.py`). The app's `OPENAI_BASE_URL`, `CODEX_BASE_URL`
  and `OLLAMA_BASE_URL` all point at it, so no model call can bypass it. Each request
  body (and response) is appended to a JSONL log together with the *step* label the
  scenario driver set.
  * `stub` mode answers chat completions deterministically from a hash of the
    (normalised) request. Structured callers get a reply their parser accepts — JSON
    for RAGAS / salary / skill extraction / LinkedIn, `[TAG:]` markers for job-fit,
    application chat and job descriptions, `[i]: score` lines for the re-ranker — so
    every caller takes its success path. No model is contacted.
  * `forward` mode relays to the host claude-proxy with at most 2 requests in flight.
  * Embeddings are always real but go through a content-keyed cache shared across runs,
    so the same text always gets the same vector and retrieval order cannot drift
    because of CPU float noise.
* **Scenario** (`scenario.py`) drives every LLM-reaching endpoint through the public API
  in a fixed order, one call per step, waiting for the proxy to go idle between steps
  so asynchronous work (RAGAS judging, embeddings, LinkedIn analysis) is attributed to
  the step that caused it. See the module docstring for the full list of flows.
* **Normalisation** (`parity_common.py`) removes what legitimately differs between two
  runs of the same code — uuids, timestamps, JWTs, generated ids, latencies, "today" —
  and nothing else.
* **Compare** (`compare.py A B`) diffs payloads (per step, as a multiset), responses
  (per step) and DB rows (per table, as a multiset), and exits 0 only when identical.

## Gates

| Gate | Command | Output (`$PARITY_OUT/<label>/`) |
|---|---|---|
| Unit + integration tests (incl. `@Tag("docker")` Testcontainers) | `PARITY_LABEL=<label> ./gradle-docker.sh <checkout>` | `gradle-test.log`, `gradle-summary.txt` |
| Payload / response / persistence parity (stub LLM) | `./run-scenario.sh <checkout> <label>` then `./compare.py baseline <label>` | `payloads.jsonl`, `responses.jsonl`, `db.jsonl`, `scenario.log` |
| E2E (real LLM) | `./e2e.sh <label> <checkout>` | `e2e.json`, `e2e-rerun-*.json`, `e2e-summary.txt` |
| Guardrail eval, spec 052 V0 (real LLM) | `./eval.sh <label> <checkout>` | `eval.jsonl`, `eval-report.md`, `eval-verdicts.txt` |

Determinism check of the harness itself: run the scenario twice on the same checkout
and compare — the result must be `IDENTICAL`:

```bash
./run-scenario.sh ../../.worktrees/baseline baseline
./run-scenario.sh ../../.worktrees/baseline baseline-rerun --no-build
./compare.py baseline baseline-rerun
```

Only one stack may run per host: `stack.sh up` takes
`$PARITY_LOCK_DIR/ai-parity-stack.lock` (through a holder process released by
`stack.sh down`); `run-scenario.sh`, `e2e.sh` and `eval.sh` each run a complete
up → work → down session. Set `PARITY_STACK_LOCK_WAIT=<seconds>` to queue instead of
failing fast.

## Stack details (`stack.sh`)

* App environment mirrors the DEV compose (`src/others/docker/compose.yaml`): profile
  `dev` (so the spec-037 fake-LLM header harness is active), provider `openai` with
  model `claude-sonnet-5`, ollama embeddings, HyDE / multi-query / compression / rerank
  off, routing on with provider `openai` only, failover on, captcha off, notification
  e-mail off, `INTERVIEWME_LLM_MAX_CONCURRENT=2`. JWT / OAuth2-JWK / BYOK master keys are
  random per `up`; nothing secret is committed.
* Harness-only settings (identical for every checkout, so parity is unaffected):
  * stub mode: `INTERVIEWME_RATE_LIMIT_CHAT_RPM=100000` and
    `BILLING_FREE_CHAT_PER_MONTH=100000`, so the ~100 scripted chat turns from one IP
    and one tenant are never cut by the per-IP limiter or the free tier;
  * forward mode (`e2e.sh`, `eval.sh`): `AI_AUDIT_RAGAS_ENABLED=false` — RAGAS judging is
    5 extra model calls per answer against a proxy shared with production, and no E2E
    test asserts on it (it is fully exercised by the stub scenario).
    `PARITY_FORWARD_RAGAS=1` turns it back on;
  * `MANAGEMENT_HEALTH_MAIL_ENABLED=false` (no SMTP locally).
* The app runs at `/` behind an nginx gateway that strips `/interviewme-app/`, exactly
  like the real edge. (A servlet context path would change `getRequestURI()` and with it
  the per-IP rate limiter and the OAuth2 audit filter.)
* The jar is built once per checkout fingerprint (HEAD + uncommitted changes under
  `src/`) with the frontend, and cached in `$PARITY_OUT/jars/`.
* **GeoNames seed data.** `db/data/geo/*.csv` is gitignored; it is generated by
  `tooling/geonames-import.py` into `$PARITY_OUT/geo/` (public data, CC BY 4.0) and added
  to the cached jar. The tool writes no header row but the Liquibase `loadData` needs
  one, so the harness prepends it.
* **Fresh-database repair.** The changelog cannot be applied to an empty database: some
  changesets create an object an earlier changeset already created (e.g.
  `oauth2_audit_log` is created by both `20260503090715-5` and `20260506160610-1`).
  Long-lived databases never replay them, so the defect is invisible on DEV/PROD. When
  boot fails with "already exists", the harness records that changeset as `MARK_RAN` and
  boots again; every repair is listed in `migration-repairs.txt` next to the run's
  outputs.

## Host-specific bits

* `gradle-docker.sh` and the `pdocker` helper in `lib.sh` run Docker through
  `sudo -n -u <you> -g docker` because the build user on the reference host is not in the
  `docker` group. Set `PARITY_DOCKER_WRAP=0` where plain `docker` works.
* Every Gradle call is serialised with `flock $PARITY_LOCK_DIR/gradle-<lock>.lock`
  (`PARITY_GRADLE_LOCK`, default `base`) and uses `--no-daemon --max-workers=2
  -Dorg.gradle.jvmargs=-Xmx1g`.
* Ports, paths and upstreams are environment variables with defaults in `lib.sh`
  (`PARITY_PORT`, `PARITY_APP_PORT`, `PARITY_PROXY_PORT`, `PARITY_DB_PORT`,
  `PARITY_UPSTREAM_LLM`, `PARITY_UPSTREAM_OLLAMA`, `PARITY_OUT`, …).

## Data rule

Everything the harness sends is synthetic or comes from the repo owner's own public
profile fixture (`e2e/src/fixtures/fernando-gomes-test-data.json`). Never feed real
visitor transcripts, names or e-mails into it, and never commit its outputs — they live
under `$PARITY_OUT` (default `/tmp/claude-<uid>/ai-parity/`).

## Reading a compare report

```
[payloads] 2210 vs 2210 records — DIFFERENT in 3/215 steps
  step 080-eval052-A1: 6 vs 6 model calls, 1 only in baseline, 1 only in impl
    - chat msgs=2 system=22302ch  <->  chat msgs=2 system=22350ch
      --- baseline
      +++ impl
      ...
```

A changed prompt also changes the stub's reply (it is a hash of the request), so the
first differing call of a step is the cause and later calls of the same step (RAGAS
judging of that reply) are usually its consequence.
