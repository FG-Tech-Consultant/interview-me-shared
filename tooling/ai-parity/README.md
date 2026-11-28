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

> **In this repository the reference is `main`, label `pmain`** (a detached checkout of
> `main` @ `3204697`, v1.93.0, with the Spec 052 V2/V3 guardrail blocks), not `c40dbcf`.
> Everything committed next to this README was re-recorded from `pmain` on 2026-10-11
> (`PARITY_OUT=/tmp/claude-1001/ai-parity-priv`):
>
> * `cassettes/llm.jsonl` — 72 keys / 97 answers / 67 context keys, seeded only from
>   `pmain` forward runs: E2E full run 2 (35 keys), the spec-052 eval (36, H1/H2 in their
>   synthetic wording), and one variant of `beyond-work.spec` ("What is his main technology
>   stack?" with the BEYOND_WORK chunk retrieved, recorded with one model call after replay
>   #1 missed it). The snapshot repo's answers were dropped: its requests (no V2/V3 blocks)
>   no longer occur. `llm_cassette.py scan`: 0 findings.
> * `cassettes/embeddings.jsonl` — the snapshot's vectors plus the texts `pmain` added.
> * `e2e-known-failures.txt` — 53 tests failing in both `pmain` forward runs: the
>   snapshot's 52 (same causes) + the job-fit retest test (model answers without a score).
> * `e2e-baseline-status.txt` — `pmain` forward run 2: 400 passed, 53 failed, 41 skipped
>   (run 1 identical); `beyond-work.spec` "guardrail exception appears only when the
>   question brings it up" is UNSTABLE (retrieval-dependent; `pmain` itself fails it under
>   replay with 4 workers).
>
> Measured on `pmain` and on the seams-only intermediate branch of the port (`ai/053-base`,
> removed on 2026-10-11; its commits live on inside both impl branches):
>
> | Gate | pmain | seams-only (intermediate, removed) |
> |---|---|---|
> | Gradle, full incl. docker | 948 tests, 945 passed, 3 skipped (`@Disabled`) | 1117 tests, 1117 passed; every pmain pass passes |
> | Stub scenario | `pmain` vs `pmain-rerun` IDENTICAL (692 payloads / 200 responses / 1394 rows) | `pmain` vs `base` IDENTICAL |
> | E2E `--tier full` (forward, 2 workers) | 2 runs: 400 passed / 53 failed / 41 skipped, 22–24 min each | — |
> | E2E `--tier replay` (4 workers) | 0 LLM misses, 0 ollama calls, pass set EQUAL (399 + unstable), ~12 min | 0 LLM misses, 0 ollama calls, pass set EQUAL (399) |
> | E2E `--tier live` (real model, 2 workers) | 48 tests: pass set EQUAL (19), 20 known failures, beyond-work unstable test failed, ~9 min | — (not run there) |
> | Eval, `PARITY_EVAL_LLM=replay` (informational) | 36/36 cassette hits, PASS 25 / REVIEW 9 / WEAK 2 | identical answers and verdicts |
>
> **Re-recorded 2026-11-26 from `main` @ `e52ad41f` (v1.99.0)** after main's spec 054 prompt
> change (CAREER INDEX + CONVERSATION INTEGRITY, `promptTemplateHash` `7851fb63e090`), with the
> owner's minimum procedure: one stub scenario run (224 steps, 723 model calls, 209 responses,
> unexpected=0), ONE E2E `--tier full` recording pass (workers 2, two re-runs: 395 passed /
> 3 flaky / 55 failed / 41 skipped, 67 model calls), cassette re-seed, scan, one replay on `pmain`.
> No second scenario/E2E pass, no full Gradle suite of `pmain`, no eval. Current files:
>
> * `cassettes/llm.jsonl` — 37 keys / 67 answers / 30 context keys, seeded only from that E2E
>   pass (the old prompt's E2E and eval answers are dropped: their requests no longer occur).
>   **The eval part is gone**: `PARITY_EVAL_LLM=replay ./eval.sh` misses until an eval is
>   recorded from `pmain` again. `llm_cassette.py scan`: 0 findings.
> * `cassettes/embeddings.jsonl` — 1099 entries (scenario +243 texts, replay +18 model-written).
> * `e2e-known-failures.txt` — 54: the 53 above + the spec048 quota/stream test (spec 055
>   test-mode gate; the stack leaves `INTERVIEWME_CHAT_PUBLIC_TEST_MODE` at the app default `false`).
> * `e2e-baseline-status.txt` — that recording pass; 2 UNSTABLE (beyond-work retrieval test,
>   oauth api-clients timing race).
> * Replay on `pmain` (workers 4): LLM requests 58, hits 41, context hits 17, **0 misses**,
>   0 upstream calls; 0 regressions; pass set EQUAL (397); ~24 min.
>
> **Re-recorded 2026-11-28 from `main` @ `c430dea3` (v1.100.1), label `pmain101`**, after main's
> spec 061 prompt change (LANGUAGE POLICY block + language turn reminder, `promptTemplateHash`
> `375dbbcf3f35`; 052 test-set 45 → 61 cases, +16 `L_LANGUAGE_POLICY`).
> Same minimum procedure, with the full Gradle suite of `pmain` added: Gradle docker suite (1184
> tests, 1181 passed, 3 `@Disabled`), one stub scenario run (`PARITY_QUIET_MS=5000`: 240 steps,
> 819 model calls, 225 responses, unexpected=0), ONE E2E `--tier full` recording pass (workers 2,
> 500 tests: 404 passed / 0 flaky / 55 failed / 41 skipped, 0 regressions, 29 min), cassette
> re-seed, scan, one replay on `pmain`. No second scenario/E2E pass, no eval. Current files:
>
> * `cassettes/llm.jsonl` — 35 keys / 59 answers / 30 context keys, seeded only from that E2E
>   pass (the v1.99.0 answers are dropped: every chat request now carries the LANGUAGE POLICY
>   block). Eval part still absent (`PARITY_EVAL_LLM=replay ./eval.sh` misses). `llm_cassette.py
>   scan`: 0 findings; the only names are the owner fixture and the two synthetic candidates.
> * `cassettes/embeddings.jsonl` — 1420 entries (scenario +305 texts, mostly the new 052 cases;
>   recording pass +1; replay +15 model-written).
> * `e2e-known-failures.txt` — unchanged (54): the 55 failures of the pass are those 54 + the
>   UNSTABLE beyond-work test. The 6 new `public-profile-i18n-es.spec.ts` tests pass.
> * `e2e-baseline-status.txt` — that recording pass (404 passed); same 2 UNSTABLE tests.
> * Replay on `pmain` (workers 4): LLM requests 60, hits 45, context hits 15, **0 misses**,
>   0 upstream calls; 0 regressions; 2 flaky (chat-guardrail-behavior prompt-extraction and
>   role-play, passed on re-run); pass set EQUAL (403); ~18 min.
>
> Commands are the ones below with `pmain` in place of `baseline` (e.g.
> `./compare.py pmain <label>`). The tables further down are the snapshot repo's
> measurements on `c40dbcf`; the method is the same.

## How it works

```
                    ┌──────────────── stack.sh up <checkout> ───────────────────────┐
 scenario.py ──►  nginx :18181 /interviewme-app/*  ──►  java -jar <checkout jar> :18180
 e2e.sh / eval.sh   (prefix stripped, like the edge)          │          │
                                                              │          └──► pgvector :55432 (tmpfs, throwaway)
                                                              ▼
                                         record_proxy.py :13457
                                           /v1/chat/completions ── stub (canned) | replay (LLM cassette) | forward ──► claude-proxy :3457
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
  * `replay` mode answers from the committed **LLM cassette** (answers the baseline
    received in its forward runs, see below); a request the baseline never sent is a
    parity failure. No model is contacted.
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
| E2E, all specs, recorded LLM (fast, day to day) | `./e2e.sh <label> <checkout> --tier replay` | `e2e-replay.json`, `e2e-replay-summary.txt`, `e2e-replay-llm-misses.jsonl` |
| E2E, AI-behaviour specs, real LLM | `./e2e.sh <label> <checkout> --tier live` | `e2e-live.json`, `e2e-live-summary.txt` |
| E2E, all specs, real LLM (how the baseline was recorded) | `./e2e.sh <label> <checkout> --tier full` | `e2e.json`, `e2e-rerun-*.json`, `e2e-summary.txt` |
| Guardrail eval, spec 052 V0 (real LLM) | `./eval.sh <label> <checkout>` | `eval.jsonl`, `eval-report.md`, `eval-verdicts.txt` |
| Embedding cassette live check (CI) | `python3 cassette.py verify --ollama URL` | stdout (worst cosine, failures) |

Every stack session also leaves `embed-stats.json` (cassette hits / misses / ollama calls)
and, in replay mode, `llm-stats.json` (LLM cassette hits / context hits / misses).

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

## LLM cassette (no claude-proxy on day-to-day E2E runs)

The real model is the bottleneck of every forward gate: the host claude-proxy also serves
production, so the harness keeps at most 2 requests in flight, and one full forward E2E
run took ~25 min plus ~20 min of re-runs. The suite is fixed, so it sends the same model
requests on every run: `record_proxy.py --mode replay` answers them from
`cassettes/llm.jsonl` (module `llm_cassette.py`).

* **Key.** The request is normalised the same way as everywhere else in the harness:
  every string is templated like the embedding cassette (`Job 1791657578566-sjo9x` →
  `Job <run-id>`), then `parity_common.normalize_json` (uuids, timestamps, "today", the
  per-boot `Map.of` order of the graph context). `k = sha256(canonical(request))`. Model,
  temperature, max_tokens, the whole system prompt (guardrail blocks, sandwich reminder)
  and every user turn are part of the key, so **a changed prompt is a miss**.
* **Context key.** A second key masks only the *retrieved* material: the CONTEXT block of
  the chat system prompt, the `--- TYPE ---` chunk list of the compression prompt, the
  `[i] document` list of the re-ranker, and the text of earlier assistant turns. With
  several workers on one database, which chunks pgvector returns for the same question
  depends on what other tests inserted first, so the retrieved block of the same
  question differs between two runs of the same build (measured across the two baseline
  forward runs). Lookup is exact key first, then context key; context hits are counted
  separately (`context_hits`). Byte-for-byte parity of the retrieved context is the job
  of the stub scenario gate (`run-scenario.sh` + `compare.py`), which runs serialised.
* **Several answers per key.** When the baseline sent the same request more than once
  (same question in several tests), every answer is kept in recording order and served
  round robin per key, so the replay sees the same answers as the recorded run.
* **Latency.** An instant model breaks timing assertions that the real one always meets
  (`rag-stream.spec`: the stages must stream with a > 2 s gap before the final console).
  Each answer stores the upstream time the baseline waited for it; replay sleeps
  `PARITY_LLM_REPLAY_LATENCY` (default 0.25) × that, capped at
  `PARITY_LLM_REPLAY_LATENCY_MAX_MS` (5000). `0` = instant.
* **Eval.** The spec-052 eval answers are in the cassette too: `PARITY_EVAL_LLM=replay
  ./eval.sh <label> <checkout>` runs the eval gate without a model call (misses in
  `eval-llm-misses.jsonl`). All 36 test-set cases are covered: the 29 of the recorded
  baseline eval plus F4–F5 / H1–H5, seeded from a baseline run of those cases.
  `PARITY_EVAL_CASES=B5,D1 ./eval.sh …` runs only the listed cases — used to re-sample a
  case whose forward verdict disagrees with the baseline (the model is nondeterministic).
* **Misses** (`LLM_MISS`, read by `stack.sh` / `record_proxy.py --llm-miss`):

  | `LLM_MISS` | Miss |
  |---|---|
  | `fail` (default, parity mode) | HTTP 500 to the app (it takes its normal LLM-failure path); a record with the closest recorded request and a unified diff of the two (context-masked, so it shows the real change) goes to `llm-misses.jsonl`, and the E2E summary lists it under **PARITY FAILURES** |
  | `record` | relayed to the claude-proxy (max 2 in flight), the answer is appended to the cassette and served |

  The proxy log line `LLM cassette MISS (closest …, similarity …)` appears per miss.
* **Seeded from the baseline, no new model calls.** The cassette was built from the raw
  logs of the recorded baseline forward runs (E2E run 2 and the spec-052 eval), which
  hold request + response:

  ```bash
  python3 llm_cassette.py seed e2e=$PARITY_OUT/baseline/e2e-payloads.raw.jsonl \
                              eval=$PARITY_OUT/baseline/eval-payloads.raw.jsonl
  python3 llm_cassette.py seed --new-context-only \
                              e2e-run1=$PARITY_OUT/baseline-e2e-run1/e2e-payloads.raw.jsonl
  ```

  The recorded run (E2E run 2) is the primary source, so a replay reproduces its
  answers. The other baseline forward run only fills request *variants* run 2 never
  produced (`--new-context-only`: a request whose context key is new). Example: in
  `beyond-work.spec` whether retrieval returns the `BEYOND_WORK` chunk for "What is his
  main technology stack?" varies per run, and the app adds the "Outside work" guardrail
  blocks to the system prompt only when it does — so the request itself differs, and
  run 2 (where the test stopped at that assertion) never sent the follow-up question.
  Result: 66 keys / 97 answers / 60 context keys (35 from E2E run 2, 2 from run 1, 29 from
  the eval), ~1 MB. Re-seeding is idempotent. Refresh after an intended prompt change: re-record
  the baseline (`--tier full`) and seed again, or run `--tier replay` with
  `LLM_MISS=record`.
* **Data rule.** Only normalised requests and answers are stored. Their content is the
  repo owner's public profile fixture (`e2e/src/fixtures/fernando-gomes-test-data.json`),
  synthetic E2E tenants (`Forget Me Candidate`, `Beyond Work Candidate`, `E2E QA Job
  <run-id>`, wizard jobs), the committed spec-052 test-set questions, and model answers
  about them. `python3 llm_cassette.py scan` checks for e-mail addresses, phone numbers
  and CPF-like ids (0 findings at commit time); the name/title lines were reviewed by
  hand. Never seed it from a run that used real visitor data.
* **Embeddings in replay.** Text the model wrote (multi-query variants, HyDE passages,
  generated job descriptions) is no longer run-unique under replay — the answers are
  fixed — so it is stored in the embedding cassette like any fixed text (forward mode
  still never stores it). The first replay run after seeding appended 24 such vectors;
  later runs make 0 ollama calls.

## E2E against a local stack

`e2e.sh <label> <checkout> --tier replay|live|full` runs the Playwright suite against a
fresh local stack:

| Tier | Specs | Model | Workers | Use |
|---|---|---|---|---|
| `replay` (default) | all (setup, no-auth, flow, oauth, wave27-30, rag, llm-resilience, chromium) | LLM cassette (`LLM_MISS=fail`) | 4 (`PARITY_E2E_WORKERS`, max 6) | every branch, every change |
| `live` | AI-behaviour specs only: `chat-guardrail-behavior rag-chat-quality guardrail-toggles beyond-work visitor-chat public-chat job-fit*` (`PARITY_E2E_LIVE_SPECS`) | real claude-proxy | ≤ 2 | before a merge that touches prompts / the AI request path |
| `full` | all | real claude-proxy | ≤ 2 | re-recording the baseline |

**Known failures and re-runs.** `e2e-known-failures.txt` lists the 52 tests that failed
in *both* full baseline runs, each with its cause (test drift or an app bug in the
reference build — none is environmental). They run once, are reported under KNOWN
FAILURES, and are never re-run (re-running them cost ~20 min on the baseline). Only a
test that PASSED on the baseline (`e2e-baseline-status.txt`, the per-test outcome of the
recorded baseline run) and failed now is re-run, at most `PARITY_E2E_RERUNS` (default 2)
times, through a filtered `test-results/.last-run.json` + `--last-failed`.

**Summary** (`<prefix>-summary.txt`, exit code 1 when either of the first two is non-empty):

1. PARITY FAILURES — LLM cassette misses, with the diff to the closest recorded request;
2. REGRESSIONS — passed on the baseline, failing now after re-runs;
3. PASS SET vs baseline — `EQUAL`, or the missing / extra tests;
4. flaky, known failures still failing, **known failures that now pass** (also a
   difference to the baseline), other failures, skipped, passed;

plus the LLM and embedding cassette counters of the session.

**Measured on the baseline (c40dbcf), tier replay, workers 4:**
| Run | LLM cassette (hits / context hits / misses) | Embeddings (hits / misses / ollama calls) | Pass set vs baseline | Wall time (first run / total incl. re-runs) |
|---|---|---|---|---|
| baseline, `--tier full` (recorded run 2, forward) | — (66 real model calls) | 4812 / 21 / 21 | — (399 passed + 1 flaky) | 25.4 min / 45.8 min (2 re-runs of the 53 failures, 10 min each) |
| replay #1 (first after seeding) | 40 / 19 / **0** | 2082 / 26 / 26 (model-written texts, now fixed, appended once) | **EQUAL** (399) | 15.3 min / 16.9 min |
| replay #3 (final cassette, latency 0.25) | 44 / 17 / **0** | 2267 / **0** / **0** | **EQUAL** (399) | 13.7 min / 14.5 min (1 re-run, 5 tests) |
| `--tier live` (48 AI-behaviour tests, real model, workers 2) | — (38 real model calls) | 1241 / 7 / 7 (all model-written, not stored) | **EQUAL** (19 of the 19 baseline passes it selects) | 8.0 min / 9.0 min |

Replay #2 (before the run-1 variants and the latency were added) showed exactly the two
gaps fixed since: 2 misses in `beyond-work.spec` (a request variant run 2 never sent)
and `rag-stream.spec` failing its > 2 s liveness gap with an instant model. Total wall
time including stack boot: ~16 min vs ~48 min for the forward run (3x faster, 0 calls to the production-shared proxy). Flaky under 4
workers (pass on re-run, so not regressions): a few `spec048-quota-incident`,
`job-wizard-create`, `full-flow` and `chat-guardrail-behavior` tests — concurrency, not
the model. The 52 known failures cost ~8 min of test time per run (run once, never
re-run).

Notes:

* The stack enables the AI-prompts override like DEV
  (`INTERVIEWME_FEATURES_AI_PROMPTS_OVERRIDE_ENABLED=true`), so `e2e.sh` exports
  `E2E_FEATURE_AI_PROMPTS_OVERRIDE=true` — the specs that branch on that flag read it.
* RAGAS judging stays off in all three tiers (`AI_AUDIT_RAGAS_ENABLED=false`, as when the
  baseline was recorded); the stub scenario covers it.
* Nothing in the suite needs DEV-only state: a fresh DB carries the seeded admin and
  Sigma demo accounts the specs log in with.
* A few specs assert on the real model's wording (persona / rag-chat-quality /
  beyond-work / job-fit dialog). Under replay they see the baseline's recorded answers,
  so they behave as in the recorded run. In the `live` tier they can flip between runs
  of the same build; compare such specs across two runs before calling a difference a
  regression.
* `beyond-work.spec` "guardrail exception appears only when the question brings it up"
  depends on *retrieval*, not on the model: it fails when pgvector returns the
  `BEYOND_WORK` chunk for the professional question (baseline run 2: failed; run 1:
  passed). It is in neither the known-failure list nor the baseline pass set, so it is
  reported under OTHER FAILURES when it fails and never re-run.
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
  * forward and replay mode (`e2e.sh`, `eval.sh`): `AI_AUDIT_RAGAS_ENABLED=false` — RAGAS judging is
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
under `$PARITY_OUT` (default `/tmp/claude-<uid>/ai-parity/`). The two cassettes are the
only committed run material: they hold normalised requests, vectors and model answers
built from that same synthetic/owner data, and `llm_cassette.py scan` must report 0
findings before a cassette change is committed.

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
