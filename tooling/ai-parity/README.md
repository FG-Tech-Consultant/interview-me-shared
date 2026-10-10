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
                                           /api/embed (ollama)  ── cassette ──(miss only)──► ollama :11434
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
  * Embeddings are served from the committed **embedding cassette** (see below): a text
    that was embedded once is never sent to ollama again.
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
| Embedding cassette live check (CI) | `python3 cassette.py verify --ollama URL` | stdout (worst cosine, failures) |

Every stack session also leaves `embed-stats.json` (cassette hits / misses / ollama calls).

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

## Nondeterminism of the app itself (and how the harness neutralises it)

Two scenario runs of the same build must compare `IDENTICAL`. Getting there surfaced
nondeterminism that is in the reference build (`c40dbcf`) itself. The harness neutralises
each one narrowly and says so here, because each rule also hides that one thing in a
comparison between branches:

| Source in the app | Symptom | Harness rule |
|---|---|---|
| `SkillTaxonomySeedService.TAXONOMY` is a `Map.of(...)`; its iteration order depends on a per-JVM random salt (`ImmutableCollections.SALT32L`), so the LadybugDB skill/domain nodes and catalog skill rows are inserted in a different order on every boot | `GraphRagService` prompt block `Relevant domains: …` and `Skills related to '…'` lines change order; `rag_audit.trace.graph.{domains,mentionedSkills}` too | `parity_common.canonical_graph_context` sorts the domain list and the related-skills lines; `domains` / `mentionedSkills` arrays are sorted |
| `LinkedInPostDraftService.buildUserMessage` builds its variables with `Map.ofEntries` | `- key: value` lines of the post-draft prompt change order | that line block is sorted |
| `UserSkillRepository.findByProfileIdAndVisibilityAndDeletedAtIsNull` has no `ORDER BY` (order follows the join with the catalog, whose ids are seeded in `Map.of` order) | public profile `skills` order; SEO `keywords` = first 10 of that list | `skills` compared as a set; `keywords` reduced to its size |
| `RagTrace.truncated` is one mutable field shared by the bounded (API) and full (async audit) DTO builds | debug trace `truncated` flips | key masked as `<racy>` |
| `ContentChangedEventListener.onProfileChanged` is `@Async` | the profile-summary embedding lands during a later step, which changes the insertion order of `content_embedding` / `document_chunk` (pgvector HNSW results and id tie-breaks → different RAG context) | `scenario.py` *settles* after every profile-content step: proxy idle **and** the embedding/chunk tables unchanged over consecutive polls |

The stub's reply seed is computed from the normalised request, so these rules also keep
stub answers (and everything derived from them: RAGAS calls, persisted messages) stable.
`compare.py` re-applies the (idempotent) normalisation when it loads a run, so a
normaliser fix applies to runs recorded earlier.

Baseline bugs the scenario pins as-is (they must stay identical, not be fixed here):
`GET api/chat/rag-audit/stats` → 500 (Instant→OffsetDateTime projection),
`POST api/linkedin/drafts` → 409 (`getProfileId` parses the e-mail as a Long),
`POST …/sections/ABOUT/suggestions` with the fake-unavailable header → 500.

## Embedding cassette (no ollama on day-to-day runs)

Tests are fixed, so the embedding of a given text is always the same vector. Calling
ollama for it on every run only costs CPU on a shared host, and float noise between
batch/single calls can even reorder retrieval. So every embedding the app asks for goes
through `cassettes/embeddings.jsonl`:

* **Format.** Line 1 is a header (`model`, `dim`, the ollama model `digest` and ollama
  version that recorded it). Each other line is `{"k", "model", "text", "v"}` with
  `k = sha256(model + NUL + text)` and `v` = base64 of little-endian float32 (exactly what
  ollama computes; it is served back as the shortest decimal that round-trips the
  float32 — the way ollama prints it). Entries are sorted by `(model, k)` and the file is
  rewritten whole on every addition, so the same vectors are the same bytes. Texts come
  only from repo fixtures, synthetic test data and stub answers.
* **Run-unique texts.** Some fixed E2E tests still embed a text that changes every run:
  the helpers put `Date.now()` (13-digit epoch millis, often with a random suffix such as
  `-grot1`) or a UUID into names and titles (`Job Posting: Anon View Job 1791653991779 …`).
  Such a text is stored once under its *template* (`… Job <run-id> …`, key =
  `sha256(model + NUL + template)`) with the real example text it was embedded from;
  every later variant is served that vector (the token is a meaningless id). Lookup is
  exact text first, then template; `template_hits` counts the latter. `verify` re-embeds
  the stored example. `cassette.py retemplate` folds existing exact entries into templates.
* **Text the live model wrote.** In forward mode (E2E, eval) the real model writes some
  embedding inputs itself — multi-query variants, HyDE passages — and they are new on
  every run by nature. The proxy recognises them (the text equals a model output it just
  relayed, or one of its lines without list numbering), embeds them with ollama, serves
  the vector and does **not** store it (`generated_misses`). These are the only misses a
  warm forward run has (~19 per full E2E run); fixed texts: 0. `cassette.py
  drop-generated <raw logs>` removes such entries recorded before this rule.
* **Modes** (`EMBED_MODE`, read by `stack.sh` / `record_proxy.py --embed-mode`):

  | Mode | Hit | Miss |
  |---|---|---|
  | `cache` (default) | cassette, ollama not called | ollama, and the vector is appended to the cassette |
  | `strict` | cassette | HTTP 500 naming the missing text (CI / offline / "prove it") |
  | `live` | ollama, compared with the cassette (dimension, cosine) | ollama |

  A miss in `cache` mode serves the vector *as the cassette stores it*, so a cold run and
  a warm run feed the app identical vectors; hit/miss counts are never written into the
  recorded payloads, so they cannot make two runs differ.
* **Proof that ollama was not called.** `stack.sh down` prints and saves
  `embed-stats.json` next to each run's outputs:
  `[stack] embeddings (cache): requests=… hits=… misses=0 ollama_calls=0 …`.
  `EMBED_MODE=strict` makes a miss fail loudly instead.
* **New tests / new words.** Just run the gate in `cache` mode: only the new texts reach
  ollama, they are appended, and the cassette diff is part of your commit.
* **Live check (CI only).** `.github/workflows/ai-embeddings-live.yml` runs on push to
  `main` (when the cassette changes) and on manual dispatch — never on a schedule. It
  starts `ollama/ollama:0.34.2`, pulls `nomic-embed-text:v1.5` (digest asserted against
  the header), and runs `cassette.py verify`, which re-embeds every text and fails on a
  dimension mismatch or cosine < 0.9999. Locally the same check is
  `python3 cassette.py verify --ollama http://127.0.0.1:11434` (it calls ollama for every
  entry — don't run it routinely).
* **Gradle tests.** No unit/integration test on any branch reaches a real ollama: the test
  profile leaves `ai.ollama.base-url` unset (embedding beans are mocked) and the few
  config tests that set one use unroutable placeholders (`http://ollama.invalid:11434`,
  `http://127.0.0.1:1`) and never call it. Nothing to stub there.
* `cassette.py stats | sort | import-cache | verify` — see its docstring.

## E2E against a local stack

`e2e.sh` runs **every** Playwright project (setup, no-auth, flow, oauth, wave27-30, rag,
llm-resilience, chromium) against a fresh local stack in forward mode, re-runs failures up
to twice and writes `e2e-summary.txt` (passed / flaky / stable failures / skipped).
Notes:

* The stack enables the AI-prompts override like DEV
  (`INTERVIEWME_FEATURES_AI_PROMPTS_OVERRIDE_ENABLED=true`), so `e2e.sh` exports
  `E2E_FEATURE_AI_PROMPTS_OVERRIDE=true` — the specs that branch on that flag read it.
* Nothing in the suite needs DEV-only state: a fresh DB carries the seeded admin and
  Sigma demo accounts the specs log in with. On the reference build every stable failure
  is a property of the build itself (test drift or an app bug), identical on every run —
  not of the local environment. The baseline list is in `$PARITY_OUT/baseline/
  e2e-summary.txt`; what matters for a branch is the *difference* to it.
* A few specs assert on the real model's wording (persona / rag-chat-quality /
  beyond-work / job-fit dialog); they can flip between runs of the same build. Compare
  such specs across two runs before calling a difference a regression.
* Specs that cannot run against a local stack at all: none found. (PROD-only checks are
  not part of this suite; `TEST_ENV=prod` must never be used — see the repo rules.)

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
  -Dorg.gradle.jvmargs=-Xmx1g`. The test gate also skips `:frontend:npmInstall`,
  `:frontend:npmBuild` and `:sboot:copyFrontend` (after `stack.sh` built a jar with the
  frontend, Gradle's task validation would otherwise fail `copyFrontend`).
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
