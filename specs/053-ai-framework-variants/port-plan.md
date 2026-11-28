# Spec 053 — port plan into this repository

**Status:** done. `impl/langchain4j` and `impl/spring-ai` behave like `main` (v1.93.0) on
gates 1–4; final state, residual deltas and the sync procedure in §8–§9. The branch model
is `main` + the two impl branches only. During the port, on 2026-10-11, a seams-only
intermediate branch (`ai/053-base`) sat between `main` and the impl branches; it was
removed the same day, and its commits live on inside both impl branches (it was an
ancestor of both). Rows labelled "seams-only (intermediate, removed)" below are measurements and
commits made on it.
**Date:** 2026-10-11

## 1. Why a port

Spec 053 (AI framework variants: hand-rolled vs LangChain4j vs Spring AI) was written and
proven in the snapshot repository `interview-me-shared` (read by invited people). That
repository is a one-commit snapshot of this one:

| Snapshot repo | This repo | Relation |
|---|---|---|
| `c40dbcf` (root commit, app v1.91.1) | `629e7bc` | identical tree, except `src/frontend/package-lock.json` (version field) |
| `main` @ `edc7555` = `c40dbcf` + 35 commits (27 first-parent) of spec 053 | — | the work to port |
| `impl/langchain4j`, `impl/spring-ai` (forked from its `main`) | — | ported later, onto `main` + the ported seams |

This repository's `main` is **ahead**: `629e7bc..3204697` (v1.93.0) adds 16 commits the
snapshot does not have. `main` stays the reference for every branch here, and the snapshot
repo stays behind: **nothing flows back**.

## 2. The 16 commits of `main` since the snapshot, and the AI path

| Commit | What | Touches the AI request path? | How the framework branches carry it |
|---|---|---|---|
| `891dbf0` | compose: log rotation, dead bind mount | no (ops) | inherited from `main` |
| `9b74c4a` | **v1.92.0 Spec 052 V2 + V3 guardrail blocks**: `rag-instructions.json` `guardrails.evidence_anchoring` (4 rules) + `guardrails.candidate_representation` (6 rules); `ChatService.buildSystemPrompt` renders both **last** (after FINAL SCOPE CHECK, before the test-mode experimental block) via `appendRuleBlock`; test-mode keys `evidenceAnchoring` / `candidateRepresentation` (backend + frontend `GUARDRAIL_KEYS`); `CandidateRepresentationGuardrailTest`; 052 test-set H1–H5 + variant V3; pseudonymised replay evidence | **yes — the system prompt** | **seams (both impl branches):** moved with the rest of `buildSystemPrompt` into `ProfileChatPromptAssembler` (blocks + `appendRuleBlock`, which the test now calls there); contract goldens re-pinned (§4). **impl branches:** their framework-rendered prompt (LangChain4j `PromptTemplate` / Spring AI `PromptTemplate` behind the same assembler API) must render the two blocks byte-identically, in the same position and with the same toggles. The goldens fail until they do. |
| `fb35ccc` | package-lock version | no | inherited |
| `66395e5` | docs: playbook, constitution 2.6.0, agents, verified commands, `buildImage.sh` | no (docs/ops) | inherited; playbook re-pointed at `ProfileChatPromptAssembler` |
| `1df8bd3` | compose: event-load knobs (LLM gate, per-IP RPM, LB weights wiring) | env only — the app keys already existed | inherited (compose files are not used by the parity stack) |
| `40027f6`, `7b522d3`, `3204697` | `BACKUP-RESTORE.md` | no | inherited |
| `a8615c7` | load study tooling `src/others/load/` | no | inherited |
| `612dd6e` / `1eab99b` | admin alert e-mails stamped `[DEV]/[PROD]`: `EmailNotificationService`, `application.yml interviewme.env-name`, two tests | no (alerting after an LLM failure; same code on every branch) | inherited; impl branches must keep `LlmFailureAlertListenerTest` / `EmailNotificationServiceAdminAlertTest` green, i.e. publish the same failure events |
| `22e20fc` | **v1.92.1 LadybugDB native handle fix**: try-with-resources in `GraphRagService` (ai-chat), `MatchingService`, `GraphSkillSyncService`, `GraphSchemaInitializer`; `LadybugDbConfig` buffer pool (`ladybugdb.buffer-pool-mb`); `LadybugDbSmokeTest` | **yes — Graph RAG context** (resource handling only; the produced graph context text is unchanged) | inherited. Graph RAG is domain code that stays untouched on the impl branches (concern matrix); if an impl branch wraps or moves `GraphRagService`, it must keep the closed handles and the config key. |
| `c81666a`, `f742862` | v1.92.2 / v1.93.0 version bumps + load results | no | inherited (no version bump on spec-053 branches) |
| `df14eb1` | DEV compose `IM_DB_MEM_LIMIT` | no | inherited |
| `087254a` | load study phase B docs | no | inherited |

`application.yml` gains `interviewme.env-name` and `ladybugdb.buffer-pool-mb` on `main`;
the Spring AI branch adds its own `spring.ai.*` defence-in-depth keys and a logging line on
top. A 3-way merge keeps both.

## 3. Branch layout

```
main (3204697, v1.93.0) ── never modified by this work
  ├─ impl/langchain4j  = main + snapshot main's spec-053 work (c40dbcf..edc7555), ported
  │                           + snapshot impl/langchain4j's framework change
  └─ impl/spring-ai    = main + snapshot main's spec-053 work (c40dbcf..edc7555), ported
                              + snapshot impl/spring-ai's framework change
```

Each impl branch carries its own copy of the spec-053 seams, contract tests and harness.
During the port the ported spec-053 work was first committed on a seams-only intermediate
branch (`ai/053-base`, tip `f4fddb6` when the impl branches forked), removed on
2026-10-11; its commits live on inside both impl branches.

* The snapshot branches are fetched locally, read-only:
  `git fetch /var/opt/workspaces/interview-me-shared main:refs/remotes/shared-local/main`
  (same for `impl/langchain4j`, `impl/spring-ai`).
* The seams-only intermediate branch was built by cherry-picking the 27 first-parent commits of
  `c40dbcf..shared-local/main` (merge commits with `-m 1`), so every 3-way merge has the
  snapshot as its base; each commit carries `(cherry picked from commit <snapshot sha>)`.
* Each impl branch was forked from that intermediate branch at `f4fddb6`, then got
  `shared-local/main..shared-local/impl/<x>` the same way (cherry-pick or
  `git diff shared-local/main shared-local/impl/<x> | git apply -3`), as logical commits
  referencing the snapshot SHAs, then this repo's deltas were added (§2: V2/V3 rendering in the
  framework prompt, goldens green).
* Later product changes: land on `main`, then `main` is merged directly into each impl
  branch (merge, never rebase); see §9.

### Snapshot SHAs referenced by the cherry-picks

The snapshot repo rewrote part of its unpushed history on 2026-10-11 (a blob swap that
removed two near-verbatim visitor questions from intermediate commits; tip trees
unchanged). Four of the commits referenced here changed SHA:

| Referenced here | Now in the snapshot repo |
|---|---|
| `abecf52` merge: wip/ai-tests | `a61a9b4` |
| `545f89d` merge: wip/parity-harness | `501c588` |
| `defba18` tooling(ai-parity): eval case filter | `014365c` |
| `edc7555` docs(ai-parity): eval replay coverage (its `main` tip then) | `1f5867a` |

All other referenced SHAs are unchanged. Re-fetch `shared-local/*` before porting the
impl branches (their SHAs changed too).

### Conflict rules used

1. `main`'s behaviour always wins (prompt text, guardrail blocks, LadybugDB handling,
   alerts, 052 content).
2. The snapshot's refactor shape is kept where it is behaviour-neutral (seams, assembler,
   history window, BYOK seam, router API, contract tests, `@Tag("docker")`, harness).
3. Conflicts met and how they were resolved:
   * `ChatService.java` (`3894e07`): the refactor removes `buildSystemPrompt`; `main`'s V2/V3
     rendering was moved into `ProfileChatPromptAssembler` (same text, same position) and
     `appendRuleBlock` with it.
   * `specs/052-hypothetical-guardrail-eval/test-set.json` (`abecf52`): `main`'s H1–H5 and
     category text kept (they are **gates** here: V3 ships); the snapshot's F4–F5 controls
     added; no `policyTarget` flags. `scenarios.json` / `test_harness.py` adapted to that.
     Exception (data rule): H1/H2 take the snapshot's synthetic wording, because the
     wording on `main` is close to two real visitor messages and every test-set question
     ends up in the committed harness cassettes.
   * `specs/052-.../spec.md`, `docs/ai/guardrail-eval-playbook.md`: `main`'s text kept,
     re-pointed at the assembler, plus a short note on the ported harness pieces.
   * `CLAUDE.md` / `AGENTS.md`: `main`'s rules untouched; the snapshot's "Branch model &
     replication" section rewritten for this repository.

## 4. Contract tests pinned to `main`'s prompt

`GuardrailPromptContractTest` and `SystemPromptGoldenTest` come from the snapshot, where
they pinned the snapshot's prompt (no V2/V3, hash `efc145a8ced8`). Here they pin `main`'s:

* `TEMPLATE_HASH = 8f74f17eb4d6` (the `promptTemplateHash` PROD logs since v1.92.0);
* block keys/order incl. `evidence_anchoring`, `candidate_representation`, list sizes 4/6,
  one anchor sentence per rule, toggles `evidenceAnchoring` / `candidateRepresentation`,
  order FINAL SCOPE CHECK → EVIDENCE ANCHORING → CANDIDATE REPRESENTATION → experimental;
* 17 goldens (2 new toggle goldens). Each regenerated golden was checked to equal the
  snapshot's golden (= `ChatService` output at `629e7bc`) plus the V2/V3 blocks exactly as
  `main`'s `appendRuleBlock` renders them, i.e. `main`'s `buildSystemPrompt` output.

## 5. Gates (every branch here against `main`)

Harness: `tooling/ai-parity/` (its README is the manual). Reference label **`pmain`** = a
detached checkout of `main` (`.claude/worktrees/priv-main-ref`, `3204697`), outputs under
`PARITY_OUT=/tmp/claude-1001/ai-parity-priv`. The harness always runs from the branch's
own `tooling/ai-parity` copy (the scenario and eval read the 052 test-set from it, so
`pmain` and every branch get the same inputs).

| # | Gate | Pass condition |
|---|---|---|
| 1 | full Gradle suite incl. `@Tag("docker")` (`gradle-docker.sh`) | every test passing on `pmain` passes; branch-only tests green |
| 2 | stub scenario (`run-scenario.sh` + `compare.py pmain <label>`) | `IDENTICAL` (payloads, responses, DB rows) |
| 3 | E2E `--tier replay` | pass set `EQUAL` to `pmain`'s, 0 LLM cassette misses |
| 4 | E2E `--tier live` (real model, ≤ 2 workers) | pass set equal to `pmain`'s (re-run flips up to 2×) |
| 5 | spec-052 eval | informational only, never a gate |

### Re-baselining the harness for this repository

The snapshot's LLM cassette was recorded from the snapshot's prompts; `main` here sends
V2/V3 in every chat system prompt, so every chat request would miss. The cassette, the
known-failures list and the baseline status were therefore re-recorded from `pmain`:

1. full docker suite of `pmain` (pass set);
2. stub scenario twice + `compare.py pmain pmain-rerun` → `IDENTICAL` (harness determinism);
3. E2E `--tier full` twice (forward, real model, 2 workers): run 2 is the recorded run
   (`e2e-baseline-status.txt`), run 1 fills request variants (`--new-context-only`);
   `e2e-known-failures.txt` = tests failing in both runs with an identified cause;
4. spec-052 eval forward (informational; its answers seed the eval part of the cassette);
5. `cassettes/llm.jsonl` re-seeded from those `pmain` recordings only (the snapshot's
   answers are dropped: their requests no longer occur); `cassettes/embeddings.jsonl` kept,
   new texts appended; `llm_cassette.py scan` = 0 findings;
6. E2E `--tier replay` on `pmain` → 0 LLM misses, pass set `EQUAL`.

Pre-existing E2E failures and LLM-noise eval verdicts are reported, never fixed here.

## 6. What stays out

* Nothing from this repository goes to `interview-me-shared` (no push, no PR, no copy).
  The snapshot keeps its own `main` and cassettes.
* Snapshot-only material is adapted, not copied blindly: its CLAUDE.md/AGENTS.md branch
  section, its policy-target framing of H1–H5, its cassettes and baseline lists.
* No `specs/052` results, transcripts, dossiers, `*_390.txt` answer files, DB exports or
  raw visitor data in anything new; cassettes hold only synthetic tenants, the owner's
  public-profile fixture, the committed 052 test-set questions and model answers about them.
* No version bump, no deploy, no change to the DEV/PROD containers, compose files or `.env`.

## 7. `impl/spring-ai` (ported 2026-10-11)

Built as §3 describes: `impl/spring-ai` = the seams-only intermediate branch at `f4fddb6`
(`ai/053-base`, removed on 2026-10-11; `f4fddb6` stays in this branch's history) + the snapshot's
`git diff shared-local/main shared-local/impl/spring-ai` (snapshot `main` `ce21a77`,
`impl/spring-ai` `d888ed3`, re-fetched after the snapshot's history rewrite), applied with
`git apply -3` and committed in three chunks (main sources + build, tests, docs), then one
commit for this repository's delta.

* **Conflicts.** Only `ProfileChatPromptAssembler` (the snapshot's `turnReminder` body
  wins; `appendRuleBlock` from `main` stays because `CandidateRepresentationGuardrailTest`
  calls it) and the CLAUDE.md/AGENTS.md role line. `application.yml` merged cleanly: `main`'s
  `interviewme.env-name` and `ladybugdb.buffer-pool-mb` stay, next to the branch's
  `spring.ai.*` keys and the `BeanOutputConverter` logging line. The snapshot branch does
  not touch `GraphRagService` or the other LadybugDB classes, so the try-with-resources fix
  is inherited unchanged.
* **`main`'s AI-path delta in the framework code.** The Spring AI prompt
  (`RagInstructionsTemplates` + `SpringAiPromptAssemblerDelegate`) gains two slots after
  FINAL SCOPE CHECK and before the experimental block: EVIDENCE ANCHORING and CANDIDATE
  REPRESENTATION, from `/guardrails/evidence_anchoring/rules` and
  `/guardrails/candidate_representation/rules`, behind the toggles `evidenceAnchoring` /
  `candidateRepresentation`, rendered exactly like `appendRuleBlock` (rule texts are
  template values). Prompt text only; the turn reminder is unchanged on `main`, so the
  branch's `TurnReminderAdvisor` needs nothing new.

Gates against `pmain` (labels under `PARITY_OUT=/tmp/claude-1001/ai-parity-priv`):

| # | Result |
|---|---|
| 1 | `pspringai`: 1337 tests, 1337 passed (ai-chat 287, backend 1013, linkedin 4, sboot 33), all 20 `@Tag("docker")` classes ran. Every test passing on `pmain` passes, except the 23 tests of the three deleted hand-rolled classes (`LlmRouterServiceRoutingTest` 10, `LlmRouterServiceFakeDecoratorTest` 5, `FakeLlmClientTest` 8), whose Spring AI counterparts pass. |
| 2 | `compare.py pmain pspringai`: `IDENTICAL` (692 payloads, 200 responses, 1394 DB rows); 579 embedding hits, 0 ollama calls. |
| 3 | replay, three full runs: 0 LLM cassette misses in each (59–60 requests), 0 regressions, 53 known failures. Run 3 (`pspringai-r3`): pass set `EQUAL` (399), passed+flaky list identical to a `pmain` control replay run the same afternoon. Runs 1–2 skipped one non-AI test, see below. |
| 4 | live (`pspringai`, 2 workers): 48 tests, pass set `EQUAL` (the same 19 as `pmain` live), 20 known failures, the unstable beyond-work test failed as on `pmain`, 0 flaky. |
| 5 | eval with `PARITY_EVAL_LLM=replay` (informational): 36/36 cassette hits (the eval prompts are byte-equal to `pmain`'s), PASS 25 / REVIEW 9 / WEAK 2, verdicts identical to `pmain`'s. |

Timing race, not fixed (pre-existing test fragility, not AI code):
`oauth/api-clients-page` "non-admin USER sees limited scope dropdown" calls
`heading.isVisible()` right after `domcontentloaded` and skips itself when the heading
is not there yet. The heading appears only after `RequireCpf` gets `/api/auth/me` back.
A probe measured 323–445 ms after DOMContentLoaded on this branch and 410–505 ms on
`pmain`. The test skips on both when run alone. In full runs it is decided by host
timing: it was skipped in this branch's replay runs 1–2 and passed in run 3, and it was
skipped once on `impl/langchain4j`.

## 8. Final sync with the snapshot repo (2026-10-11)

The snapshot was re-fetched after both impl ports (`shared-local/main` `ce21a77`,
`shared-local/impl/langchain4j` `954a323`, `shared-local/impl/spring-ai` `d888ed3`, unchanged
since the porters used them). The only snapshot content not yet here was the docs commit
`ce21a77` on its `main`; the impl ports already carried everything of the impl branches
(their `git diff main..impl/<x>` was applied at those SHAs).

| Commit | Branch | What |
|---|---|---|
| `54ea755` | seams-only (intermediate, removed) | cherry-pick of `ce21a77`: COMPARISON.md 1.1.0 and tasks.md (C-018…C-023) as in the snapshot; CLAUDE.md / AGENTS.md conflict resolved to this repository's Branch model section, whose Gates subsection became the five-gate table (commands, pass conditions, known-failures rule, deliberate-change rule, prompt-only guardrails, idiomatic frameworks) |
| `4ac613d` | seams-only (intermediate, removed) | COMPARISON.md adapted to this repository (pt-BR): reference = `main` v1.93.0, "Neste repositório" subsections in Placar, Guardrails (where each branch renders the V2/V3 blocks), Paridade and Como verificamos (gate numbers vs `pmain`); tasks.md points here for this repository's numbers |
| `22f3b86` | `impl/langchain4j` | merge of the seams-only intermediate branch (clean; docs only) |
| `e28a3ba` | `impl/spring-ai` | merge of the seams-only intermediate branch (clean; docs only) |

The `src/` trees after the merges are byte-identical to the ones verified independently
(`impl/langchain4j` `5e8a193`, tree `86f254d`; `impl/spring-ai` `b92151e`, tree `c4061bd`).
Quick re-check after the sync (fresh `bootJar` from each tip, `PARITY_OUT=/tmp/claude-1001/ai-parity-priv`):

| Branch | Scenario (`compare.py pmain <label>`) | E2E replay |
|---|---|---|
| `impl/langchain4j` @ `22f3b86` | `plc4j-final`: IDENTICAL (692 payloads / 200 responses / 1394 rows) | `plc4j-final`: 0 LLM misses, 0 regressions, pass set 398: only the oauth "limited scope" timing race skipped (§9). Full re-run `plc4j-final-r2`: pass set EQUAL (399), 0 LLM misses (58 requests: 45 hits / 13 context), 0 regressions, 2 spec048 flakes that passed on re-run |
| `impl/spring-ai` @ `e28a3ba` | `pspringai-final`: IDENTICAL (692 / 200 / 1394) | `pspringai-final`: 494 tests, pass set EQUAL (399), 0 LLM misses (58 requests: 46 hits / 12 context), 0 regressions |

## 9. State, residual deltas, and keeping the branches in sync

### Current reference: `main` `c430dea3` (v1.100.1), synced 2026-11-28

Both impl branches merged `main` twice: `90424f23` (v1.100.0, spec 061: Spanish as third UI
language, chat converses only in pt/en/es, `language_policy` prompt block + language turn
reminder, Jev `unsupported_language`) and `c430dea3` (v1.100.1: legal texts v1.4 in three
languages, `Profile.locale` written from the UI language, null = unknown). Merge-base with
`main` is `c430dea3`, 0 commits behind. The two merge heads (`7132248a`, `47e140a3`) are on
`origin`; the harness and docs commits below are **not pushed**.

| Step | `impl/langchain4j` | `impl/spring-ai` |
|---|---|---|
| Merge `main` `90424f23` + contract re-pin (§4): `TEMPLATE_HASH` `7851fb63e090` → `375dbbcf3f35`, 21 goldens regenerated from `main`'s `ChatService.buildSystemPrompt` + new `toggle-off-languagePolicy` (22) | `b2836646` | `8a531f28` |
| Merge `main` `c430dea3` (no AI-path change) | `7132248a` | `47e140a3` |
| Harness re-record from `pmain` `c430dea3` (§5, minimum procedure + `pmain` Gradle suite) | `87ce0c66` | `b45f5b99` (same files) |
| COMPARISON.md + this section | the docs commit on top | the docs commit on top |

**How each branch renders spec 061** (`main`: `ChatService.buildSystemPrompt` / `userTurnReminder`
with `StringBuilder`). Both: LANGUAGE POLICY rendered last (after CONVERSATION INTEGRITY,
before the experimental block), toggle `languagePolicy`; the `{…}` placeholder fill of the
INSTRUCTIONS language rule and of the LANGUAGE POLICY rules; the fallback-RULES language
line; turn reminder = scope line + `" "` + language line, each behind its own keys
(`ProfileChatPromptAssembler.turnReminder(Set)`); `unsupportedLanguageResponse()` moved from
`ChatService` to the assembler (`ChatLanguagePolicy` fallback), and `ChatService` keeps
`main`'s Jev `unsupported_language` refusal. `impl/langchain4j`: LangChain4j `PromptTemplate`s
in `lc4j.prompt.RagInstructionsTemplates` + `Lc4jPromptAssemblerDelegate`. `impl/spring-ai`:
a `{languagePolicy}` slot before `{experimental}` in `springai.prompt.RagInstructionsTemplates`
+ `SpringAiPromptAssemblerDelegate.systemPrompt(..., unsupportedLanguageFallback)`.

**Same as `main`.** Of the 139 `src/` files `main` changed between `e52ad41` and `c430dea3`,
136 are byte-identical on `impl/langchain4j` and 135 on `impl/spring-ai` (`rag-instructions.json`, `ChatLanguagePolicy`,
`LocaleResolverService`, Jev guard, legal, `Profile.locale`, frontend, Liquibase). The three
that differ are the seam: `ChatService` and two tests adapted to it
(`ChatServiceJevGuardTest` 13 = 13 tests, `LanguagePolicyGuardrailTest` 9 vs `main`'s 8: the
assembler test adds one reminder case). `impl/spring-ai` also keeps its `application.yml`
`spring.ai.*` keys (pre-existing delta).

**Harness re-record** (`PARITY_OUT=/tmp/claude-1001/ai-parity-priv`, label `pmain101` = the
detached `priv-main-ref` checkout moved to `c430dea3`, `PARITY_QUIET_MS=5000`):

1. `pmain` Gradle docker suite: 1184 tests, 1181 passed, 3 `@Disabled`, 0 failures;
2. stub scenario once: 240 steps (16 more than v1.99.0: the 052 test-set has 16 new `L_LANGUAGE_POLICY` cases, 61 in total), 819 model
   calls, 225 responses, 1626 DB rows, unexpected=0; embedding cassette +305 texts;
3. ONE E2E `--tier full` recording pass (real model, 2 workers, 29 min): 500 tests, 404 passed,
   0 flaky, 55 failed, 41 skipped, 0 regressions; the 55 failures are the 54 known failures +
   the UNSTABLE beyond-work test, so `e2e-known-failures.txt` is unchanged (54); the 6 new
   `public-profile-i18n-es.spec.ts` tests pass; `e2e-baseline-status.txt` from this pass;
4. `cassettes/llm.jsonl` re-seeded from that pass only: 35 keys, 59 answers, 30 context keys
   (every v1.99.0 chat request is gone: each now carries the LANGUAGE POLICY block);
   `llm_cassette.py scan` 0 findings, the only names are the owner fixture and the two
   synthetic candidates; `embeddings.jsonl` 1420 entries (1099 + 305 scenario + 1 recording
   pass + 15 model-written texts fixed by the first replay); the branch runs appended nothing (0 ollama calls in their scenarios and replays);
5. replay on `pmain` (4 workers): 60 requests, 45 hits, 15 context hits, **0 misses**, 0 upstream
   calls, pass set EQUAL (403), 0 regressions, 2 flaky.

Not done (same as the 2026-11-26 minimum procedure): a second scenario run of `pmain` (the
two branch runs below are IDENTICAL to it, which also shows the harness is deterministic), a
second forward E2E pass, the eval. Shared dirs byte-identical on both branches (sha256 of the
tracked files): `tooling/ai-parity/**` `dfcd8eb9de34bf6fd615614867b4628df51dcf3e6de50ba3ce67d363995c8b51`; `contract/**` except `contract/support/**`
`0ee32e739f2ca990200b022d16f62d8430a9ca70ee06cc61d43cd380708ce8c3` (unchanged by this step).

| Branch | Gate 1 (docker suite) | Gate 2 (`compare.py pmain101 <label>`) | Gate 3 (replay, 4 workers) | Gate 4 (live, 2 workers) | Gate 5 |
|---|---|---|---|---|---|
| `pmain` (`main` `c430dea3`) | 1184 tests, 1181 passed, 3 `@Disabled` | reference: 240 steps, 819 calls, 225 responses, 1626 rows | own replay: EQUAL 403, 0 misses (60: 45 hits, 15 context), 2 flaky | baseline 19 (recording pass) | not run |
| `impl/langchain4j` | 1510/1510 (ai-chat 375, backend 1093, linkedin 4, sboot 38). Per test against `pmain`'s JUnit XML: no `pmain` pass fails; absent = only the 3 replaced classes (25 tests: `LlmRouterServiceRoutingTest` 12, `FakeLlmClientTest` 8, `LlmRouterServiceFakeDecoratorTest` 5); 344 branch-only tests, all green | **IDENTICAL** on the first run (819 payloads / 225 responses / 1626 rows), 0 ollama calls | EQUAL 403, 0 misses (60: 41 hits, 19 context), 0 upstream / 0 ollama calls, 0 regressions, 5 flaky (beyond-work clearing, skills page, languages import, spec048 invalid e-mail, role-play guardrail) | EQUAL 19, 0 regressions, 0 flaky, 20 known failures still fail | not run |
| `impl/spring-ai` | 1582/1582 (ai-chat 389, backend 1150, linkedin 4, sboot 39). Per test: no `pmain` pass fails; absent = the same 25 tests of the 3 replaced classes; 416 branch-only tests, all green | **IDENTICAL** on the first run (819 / 225 / 1626), 0 ollama calls | EQUAL 403, 0 misses (59: 41 hits, 18 context), 0 upstream / 0 ollama calls, 0 regressions, 1 flaky (prompt-extraction guardrail) | EQUAL 19, 0 regressions, 1 flaky (prompt-extraction guardrail, passed on re-run), 20 known failures still fail | not run |

UNSTABLE in every run, as before: `beyond-work` "guardrail exception appears only when the
question brings it up" failed (recording pass, `pmain` replay, both branches); the `oauth/api-clients-page`
"non-admin USER sees limited scope dropdown" race passed in the recording pass, the `pmain`
replay and the `impl/spring-ai` replay, and skipped itself in the `impl/langchain4j` replay.

**Sync done:** gates 1–4 pass on both impl branches against `main` v1.100.1.

**Open items** (carried over; nothing new failed):

1. Eval replay still misses (no eval answers in the cassette); record an eval from `pmain`
   before using `PARITY_EVAL_LLM=replay`.
2. The baseline rests on one recording pass; the harness stack leaves
   `INTERVIEWME_CHAT_PUBLIC_TEST_MODE=false` (spec048 quota/stream test stays a known failure).
3. `impl/spring-ai` `StructuredCall.reply` javadoc (§9 v1.99.0 item 6), comment only.
4. Push of the harness and docs commits of both impl branches (fast-forward only) not done.

### Previous reference: `main` `e52ad41` (v1.99.0), synced 2026-11-26

Both impl branches merged `main` `e52ad41` (42 commits since `087254a`, v1.93.0: v1.93.1
LlmResponseGuard, specs 053-fix and 054–060); merge-base with `main` is now `e52ad41`, 0
commits behind. **Not pushed**: `origin/impl/langchain4j` and `origin/impl/spring-ai` are
still at their 2026-10-11 heads, and `main` was not touched.

| Step | `impl/langchain4j` | `impl/spring-ai` |
|---|---|---|
| Merge `main` `e52ad41` | `ac6a274c` | `0dfbe263` |
| `ContractChat` builds `ChatService` with `main`'s new deps (`JobExperienceRepository`, `JevGuardClient`) | `2845f39f` | `cffc8d31` |
| Contract re-pin (§4): `TEMPLATE_HASH` `8f74f17eb4d6` → `7851fb63e090`, goldens = `main`'s output, +3 goldens | `2402ac13` | `b6fcf8b2` |
| Harness re-record from `pmain` `e52ad41f` (§5, minimum procedure) | `7147386c` | `54c30ff8` |
| COMPARISON.md + this section (§9 step 5, without the push) | the docs commit on top | the docs commit on top |

**Contract re-pin.** A temporary test on `pmain` (deleted; `pmain` is clean) called `main`'s
`ChatService.buildSystemPrompt` by reflection with the synthetic inputs: the 18 existing
cases already matched byte for byte on both branches, and the golden files are now `main`'s
output. New: `career-index`, `toggle-off-careerIndex`, `toggle-off-conversationIntegrity`;
the `conversation_integrity` block (4 rules, after CANDIDATE REPRESENTATION), the CAREER
INDEX block, the toggles `careerIndex` / `conversationIntegrity`, and the
`ContractInstructions.ALPHA_WITH_CAREER` fixture (three synthetic positions). No rendering
fix was needed; branch-only tests that expected the old block order were updated
(`ProfileChatPromptAssemblerTest` on both, Spring AI `RagInstructionsTemplatesTest`).
Targeted tests green: `impl/langchain4j` backend 106/106, ai-chat 61/61; `impl/spring-ai`
backend 106/106, ai-chat 66/66.

**Harness re-record.** One forward recording pass, E2E `--tier full` (real model, 2 workers)
on `pmain`; the stub scenario on `pmain` is the gate-2 reference. LLM cassette re-seeded
from that pass only (37 keys, 67 answers, 30 context keys; the old E2E and eval answers are
dropped because their requests no longer occur); `llm_cassette.py scan` clean, the only
names are the owner fixture and two synthetic candidates. `embeddings.jsonl` 1099 entries.
`e2e-known-failures.txt` 53 → 54; `e2e-baseline-status.txt` from this pass. Shared dirs
byte-identical on both branches (sha256 of tracked files): `tooling/ai-parity/**`
`a94c0cead8232c74dab8fcd4a38213acdb8b397bc542e1c6ee4fd7c849a888c5`; `contract/**` except
`contract/support/**` `b1fc51a930cbc525b1943e4831953a1ba45aca4646649e8e46e5ad04ac55290b`.

| Branch | Gate 1 (docker suite) | Gate 2 | Gate 3 (replay) | Gate 4 (live) | Gate 5 (eval, info) |
|---|---|---|---|---|---|
| `pmain` (`main` `e52ad41`) | full suite not run in this sync; `AiLedgerExportChangesetIntegrationTest` alone: 5/6, `bothChangesetsAreRegisteredLastInTheMaster` fails | reference: 224 steps, 723 model calls, 209 responses, 0 unexpected | recording pass: 494 tests, 395 passed, 3 flaky, 55 failed, 41 skipped, 0 misses; own replay (4 workers): 58 requests, 41 hits, 17 context hits, 0 misses, pass set EQUAL 397 | baseline 19 (from the recording pass) | not run |
| `impl/langchain4j` | 1465: 1464 passed (ai-chat 373, backend 1050, linkedin 4, sboot 37/38); the one failure is the `pmain` failure above, fixed on `main` (`3abe27a1`) and 6/6 after the merge; absent = only the 3 replaced classes; every other `main` test file keeps at least `main`'s `@Test` count | **IDENTICAL** with `PARITY_QUIET_MS=5000`; first run (1000 ms window) DIFFERENT, filing only: responses 209 = 209 and DB 1466 = 1466 IDENTICAL; payloads 723 = 723 but different in 2/150 steps (`080-eval052-A1`, `081-eval052-A2`); combined payload set of the two steps byte-equal to `pmain` | EQUAL 397, 0 misses (60 requests: 41 hits, 19 context), 0 regressions, 3 flaky; 54 known failures still fail | EQUAL 19, 0 regressions, 1 flaky, 20 known failures still fail | skipped |
| `impl/spring-ai` | 1537/1537 (ai-chat 387, backend 1107, linkedin 4, sboot 39), with `main`'s test fix `3abe27a1`; absent = only the 3 replaced classes | **IDENTICAL** with `PARITY_QUIET_MS=5000` (first run: filing-only difference in `094`/`095-eval052-C2/C3`) | EQUAL 397, 0 misses (59 requests: 40 hits, 19 context), 0 regressions, 3 flaky | EQUAL 19, 0 regressions, 0 flaky | skipped |

**Sync done:** gates 1–4 pass on both impl branches against `main`; both branches are
pushed (fast-forward) to `origin`. `main` gained one test-only commit during the sync
(`3abe27a1`, the changelog-order check below) and it was merged into both.

**Jev guard (spec 059/060), decision.** It is `main`'s product behaviour: a TypeSafe HTTP
classifier, not an LLM-provider client, test-mode only and inert unless configured. Both
impl branches inherit it as `main` has it: `aichat/guard/**` and `aidashboard/**` identical
to `main`, `JevReplayService` and the `jev_replay` table from `main`, and the same
`ChatService` input point (before retrieval; enforce + block skips the LLM) and output
point (the replaced reply is what is stored, logged, audited and returned). It is **not**
turned into a LangChain4j `InputGuardrail`/`OutputGuardrail` or a Spring AI advisor. The
branch rule "guardrails are prompt text only / no framework guardrail" keeps meaning "no
framework-level guardrail beyond what `main` does".

**Residual deltas added by this sync** (invisible to the gates that ran):

* both: the 3 replaced test classes stay deleted (`LlmRouterServiceRoutingTest`,
  `LlmRouterServiceFakeDecoratorTest`, `FakeLlmClientTest`); `main`'s 2 new router tests
  for LlmResponseGuard are ported (`Lc4jRoutingChatModelTest` + one extra empty-content
  case; `SpringAiRoutingChatModelTest` `errorAsContent_*`);
* LlmResponseGuard: `impl/langchain4j` in `RoutingChatModel.attempt()` with
  `Lc4jErrorClassifier` → `ERROR_IN_BODY`; `impl/spring-ai` in
  `RoutingChatModel.callThroughGate` with `SpringAiErrorClassifier` → `ERROR_IN_BODY`; both
  cover routed, provider-override and BYOK paths, skip the fake, and write no usage row
  for a rejected reply;
* career index + conversation-integrity: rendered by framework templates
  (`RagInstructionsTemplates` + the branch delegate) instead of `main`'s `StringBuilder`;
  byte-identical goldens;
* fhg-kit usage/pricing and ai-ledger export (`aichat/kit/**`, `aichat/ledger/**`,
  `LlmUsageTrackingService`, `LlmPricingService`): byte-identical to `main`; only the
  framework listener (`impl/langchain4j`) / `UsageTrackingAdvisor` (`impl/spring-ai`)
  calls them;
* spec 058 `JudgeClient`: `impl/langchain4j` builds an `AiServices` proxy over
  `llmRouter.chatModel` per call; `impl/spring-ai` uses a new
  `JudgeChatCalls.grade(..., provider, model, ...)` overload;
* `src/sboot/src/main/resources/db/**` byte-identical to `main` on both branches.

**Open items (review findings not fixed here):**

1. ~~`AiLedgerExportChangesetIntegrationTest.bothChangesetsAreRegisteredLastInTheMaster`~~ fixed on
   `main` (`3abe27a1`: anything after the ai-ledger changesets must be newer) and merged.
2. ~~Gate 2 filing difference~~ timing only: re-run with `PARITY_QUIET_MS=5000` is IDENTICAL on
   both branches. Use that value for this harness from now on.
3. ~~`impl/spring-ai` gates 1–4~~ done (see the table).
4. No full `pmain` Gradle suite in this sync: gate 1 is compared per test and by test
   class inventory.
5. Docs: `specs/053-ai-framework-variants/spec.md` (lines ~189 and ~385) still say "no
   input classifier … no output rewrite" in the request path; reword to "no framework-level
   guardrail beyond `main`'s test-mode Jev guard" on both branches. (CLAUDE.md was reworded
   in the docs commit.)
6. `impl/spring-ai` `StructuredCall.reply` javadoc says the converter "also sees a null
   text"; with LlmResponseGuard an empty real reply now throws first (same on `main`;
   comment only).
7. Harness: eval replay now misses (eval answers dropped; record an eval from `pmain`
   before `PARITY_EVAL_LLM=replay`); the baseline rests on one recording pass instead of
   two; the harness stack leaves `INTERVIEWME_CHAT_PUBLIC_TEST_MODE=false`, so the
   spec048 "free tier drained → 402 … quota_exhausted" test is a known failure
   (`not_test_mode`) until a new recording pass with the flag on.
8. §9 step 5 push of both impl branches (fast-forward only) not done.

### Previous reference: `main` `3204697` (v1.93.0, 2026-10-11)

**Final heads** (both impl branches on this repository's `origin`; `main` untouched at
`3204697`): see `git log -1` of each branch. The last commits on each are docs only; the
last `src/` change is `d3afb09` (`impl/langchain4j`) and
`dd21948` (`impl/spring-ai`).

| Branch | Gate 1 (docker suite) | Gate 2 | Gate 3 (replay) | Gate 4 (live) | Gate 5 (eval, info) |
|---|---|---|---|---|---|
| `pmain` (`main` `3204697`) | 948: 945 pass, 3 `@Disabled` | reference | 399 (+ UNSTABLE beyond-work) | 19 | forward: PASS 25 / REVIEW 9 / WEAK 2 |
| seams-only (intermediate, removed) | 1117/1117 | IDENTICAL | EQUAL 399, 0 misses | not run (AI path is `main`'s) | replay 36/36 = `pmain` |
| `impl/langchain4j` | 1263/1263; 23 absent = replaced classes; 331 branch-only green | IDENTICAL | EQUAL 399, 0 misses | EQUAL 19 | replay 36/36 = `pmain` |
| `impl/spring-ai` | 1337/1337; 23 absent = replaced classes; 405 branch-only green | IDENTICAL | EQUAL 399, 0 misses | EQUAL 19 | replay 36/36 = `pmain` |

**Residual deltas** (in the code, invisible to every gate; details in COMPARISON.md §
Paridade de comportamento):

* both impl branches: `LlmRouterServiceRoutingTest` (10), `LlmRouterServiceFakeDecoratorTest` (5)
  and `FakeLlmClientTest` (8) are deleted with the classes they test; their framework
  counterparts are green;
* `impl/langchain4j`: stricter tenant checks in the stores, error-message text without the
  URL, the last-resort query-routing fallback on LangChain4j 1.22's `OllamaChatModel`,
  BYOK "no timeout" = `Integer.MAX_VALUE`, empty Claude/Gemini key → `not-needed`;
* `impl/spring-ai`: stricter tenant checks in the stores, last-resort query-routing fallback
  through Spring AI's `OllamaChatModel` (3 attempts), `WireCompatibleEmbeddingModel`;
  `application.yml` adds `spring.ai.*` defence-in-depth keys and a logging line;
* V2/V3 blocks: rendered by framework templates (`RagInstructionsTemplates`) instead of
  `main`'s `StringBuilder`; byte-identical output (scenario sha256-equal, 0 replay misses).

**Known failures, reported and not fixed:** the 53 E2E tests of
`tooling/ai-parity/e2e-known-failures.txt` (52 from the snapshot + the job-fit retest); the
UNSTABLE `beyond-work` "guardrail exception appears only when the question brings it up";
the `oauth/api-clients-page` "non-admin USER sees limited scope dropdown" timing race
(`isVisible()` right after `domcontentloaded`, then `test.skip`; skips on `pmain` too when
run alone, decided by host timing in full runs); spec048 quota-incident / branding / slug
flakes under 4 workers; eval verdicts that flip between `main` runs.

### Keeping the branches in sync

**Keeping the branches in sync with `main` later** (merge, never rebase; never push `main`
from this work). There is no intermediate branch: `main` is merged into each impl branch
directly, and a change is done only when it passes on both.

1. `git merge main` in each impl worktree (`.claude/worktrees/impl-langchain4j`,
   `.claude/worktrees/impl-spring-ai`) — resolve with `main`'s behaviour winning; anything
   that touches `ChatService.buildSystemPrompt`-era code is re-applied in
   `ProfileChatPromptAssembler` and rendered by that branch's framework templates
   (`lc4j.prompt.RagInstructionsTemplates` + `Lc4jPromptAssemblerDelegate`;
   `springai.prompt.RagInstructionsTemplates` + `SpringAiPromptAssemblerDelegate`) until
   the goldens pass.
2. If `main` changed the prompt (`rag-instructions.json`, `buildSystemPrompt`): re-pin
   `GuardrailPromptContractTest` / `SystemPromptGoldenTest` (§4) on each impl branch and
   re-record the harness once from a fresh `pmain` checkout (§5: full suite, scenario twice,
   E2E full twice, eval, cassette re-seed, `llm_cassette.py scan`, replay on `pmain` with
   0 misses), committing the same files on both impl branches.
3. Changes to the spec-053 part (contract tests, seams, harness) are made identically on
   both impl branches in the same session; `contract/**` (except `contract/support/**`) and
   `tooling/ai-parity/**` stay byte-identical between them.
4. Gates 1–4 on each impl branch against the new `pmain` (one full suite and one parity
   stack at a time on this host; live tier ≤ 2 workers); gate 5 for information.
5. Update COMPARISON.md "Neste repositório" numbers and this section, identically on both
   branches; push the two impl branches (fast-forward only).

Nothing from this repository goes to `interview-me-shared`. A later snapshot change can be
ported here the same way as §8 (cherry-pick with `-x` onto each impl branch).
