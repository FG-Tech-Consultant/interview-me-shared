# Spec 050 — Close the eval loop + harden RAG audit PII

**Version:** v1.90.0
**Status:** implemented — DEV + PROD (v1.90.0)
**Depends on:** Spec 039 (consent/forget-me), Spec 043 (RAG audit console), Spec 049 (LLM telemetry)

## Problem

Three findings, in ROI order. The first was not in the original framing and outranks it.

### 1. `rag_audit` was leaking through forget-me (LGPD Art. 18)

Spec 043 made the RAG audit always-on. Each row carries:

- `question` — the visitor's raw question (TEXT)
- `trace` jsonb — `DocRef.snippet` (retrieved candidate context), `HistoryMsg.content`
  (conversation history), `FinalPrompt.text`, `Compression.beforeText/afterText`, and
  the answer

`ForgetMeRepository` deleted `chat_message`, `chat_session`, `job_application`,
`visitor*` and `job_posting_visit`. **`rag_audit` was not in the list.** A data subject
exercised deletion, received a confirmation with counts, and a complete copy of the
conversation stayed behind. There was also no retention purge, so the table grew forever.

### 2. RAGAS judge calls were polluting Spec 049 cost analytics

`RagasEvaluationService` called `completeWithRequest(tenantId, …)` with a null
`requestKind`, which resolved to `DEFAULT_REQUEST_KIND = "UNSPECIFIED"` and was written
to `llm_usage_event` indistinguishably from real chat. With `ragasEnabled = true` by
default, the cost analytics shipped in Spec 049 were inflated by grading traffic from
day one.

### 3. Quality scores could not be attributed to anything

`AiPromptDefaults` (718 lines of prompt) carries no version marker.
`AiPromptOverride` records `updated_at`/`updated_by` but not the text.
`SalaryPrompts.PROMPT_VERSION` exists but its only use is a cache key. So the RAGAS
scores on `rag_audit` were a time series with no independent variable — a regression was
visible but never attributable.

### 4. The judge was not measuring what it claimed

`RagasEvaluationService` was 96 lines: one fixed prompt asking a model for three numbers,
parsed back with `(faithfulness|relevance|groundedness)\s*[:=]\s*(\d+...)`. Real RAGAS
decomposes an answer into atomic claims and entails each against the context; answer
relevancy reverse-generates questions and compares embeddings. A holistic self-rating
clusters in a narrow band regardless of actual quality — which is why the data collected
on every message since Spec 043 never discriminated between retrieval strategies. The
judge was also the same model that produced the answer, and LLM judges favour their own
generations.

## Scope

Implemented: items 1, 2, 3, 5, 6 from the analysis.

Item 4 (make CI run tests) was descoped at the time, because the suite was red and
fixing it was a separate job. It was picked up afterwards on a follow-up "resolve tudo":
the 129 failures are fixed and CI now runs the tests. See Post-scope in `tasks.md`.

## User stories

- **US-1** — As a data subject, when I exercise forget-me, no copy of my conversation
  survives in the audit tables.
- **US-2** — As an operator, `rag_audit` ages out on a retention window instead of
  growing forever.
- **US-3** — As an operator reading cost analytics, evaluation spend is separable from
  conversation spend.
- **US-4** — As an engineer changing a prompt, I can see quality and cost before and
  after that specific revision.
- **US-5** — As an engineer, faithfulness tells me the share of claims the context
  supports, with the numerator and denominator visible.
- **US-6** — As an engineer, I can run a golden dataset against the real pipeline and get
  per-case and aggregate scores with a baseline verdict.

## Acceptance criteria

| # | Criterion | Verified by |
|---|-----------|-------------|
| AC-1 | Forget-me deletes `rag_audit` by session token and by visitor id | `ForgetMeServiceTest` |
| AC-2 | The `rag_audit` delete runs BEFORE the `chat_session` delete | `ForgetMeServiceTest.forgetAnon_deletesRagAuditBeforeChatSessions` |
| AC-3 | A run that removed only audit rows is not reported as a no-op | `ForgetMeServiceTest` |
| AC-4 | Nightly purge deletes rows past `ai.audit.retention-days`, in batches | `RagAuditPurgeSchedulerTest` |
| AC-5 | Retention ≤ 0 disables the age-based purge | `RagAuditPurgeSchedulerTest` |
| AC-5b | Orphaned rows (chat_session gone) are swept even with retention off | `RagAuditPurgeSchedulerTest`; verified live on DEV — the 04:20 UTC tick removed 1 real orphan |
| AC-6 | Judge calls carry `request_kind = RAGAS_EVAL` | `RagasEvaluationService.REQUEST_KIND` |
| AC-7 | Telemetry excludes eval traffic by default, includes it when asked for by kind | `TelemetryFilterTest` |
| AC-8 | `prompt_hash` is written to `rag_audit` and `llm_usage_event` | `PromptHashTest`, `RagAuditServiceTest` |
| AC-9 | Stats can be grouped by prompt revision | `RagAuditRepository.aggregateByPromptHash` |
| AC-10 | Faithfulness = supported claims / total claims | `RagasEvaluatorTest` |
| AC-11 | Missing verdicts count as unsupported (denominator cannot shrink) | `RagasEvaluatorTest` |
| AC-12 | An answer with no claims is unmeasured, not 1.0 | `RagasEvaluatorTest` |
| AC-13 | Every metric degrades to null, never 0.0 | `RagasEvaluatorTest`, `RagAuditServiceTest` |
| AC-14 | Context precision is rank-weighted | `RagasEvaluatorTest` |
| AC-15 | Judge replies parse from fenced/prose/embedded JSON | `JudgeClientTest` |
| AC-16 | Unauthored GROUNDED templates are skipped, not scored | `RagEvalRunnerTest` |
| AC-17 | Aggregates average only measured values and report n | `RagEvalRunnerTest` |
| AC-18 | A threshold on an unmeasured metric is a violation, not a pass | `RagEvalRunnerTest` |

## Surface area

**New config** (`ai.eval.*`): `judge-provider`, `judge-model`, `sampling-rate`,
`max-claims`, `relevancy-questions`, `context-char-limit`, `answer-char-limit`.
**New config** (`ai.audit.*`): `retention-days` (90), `purge-batch-size` (5000).

**New endpoint:** `POST /api/admin/rag-eval/run` (ADMIN).

**Migrations:** `20260819032919` (rag_audit indexes), `20260819033019` (prompt_hash),
`20260819033119` (RAGAS metric columns).

## Out of scope

- A CI gate on the golden-dataset run itself (it costs tokens and needs authored ground
  truth). Unit/integration tests DO run in CI as of this spec.
- Backfilling `prompt_hash` or the new metric columns on historical rows — the source
  answers age out with retention, and fabricating values would corrupt the baseline.
- Renaming `relevance` / `groundedness`. See the migration comment for what each holds now.
- A frontend surface for the eval report; the endpoint returns the full JSON.

## Known gaps

- **The eval suite still gates nothing.** `RagEvalReport.BaselineComparison` is emitted
  in the shape a CI gate would consume, but no job calls the endpoint — a run costs real
  tokens and needs a seeded profile with authored ground truth. (The 129 pre-existing
  test failures that originally sat here were root-caused and fixed; see below.)
- **GROUNDED cases ship as templates.** The bundled dataset's reference answers are
  `REPLACE ME` placeholders and are skipped at runtime. Context precision/recall stay
  unmeasured until someone authors real ground truth per profile.
- **The judge grades its own output, by decision.** `ai.eval.judge-provider` is
  deliberately left unset: this is a demo/product under construction and a second paid
  provider is not available for grading right now. Consequence to keep in mind when
  reading the numbers — LLM judges favour their own generations, so faithfulness here
  is biased optimistic and is only trustworthy as a RELATIVE signal (same judge, before
  vs after a prompt change), never as an absolute score. `judge_model` is persisted per
  row so the day a separate judge is wired in, the discontinuity is visible rather than
  looking like a quality jump.
- **Async audit race leaves a window.** The `rag_audit` write is `@Async`, so a
  forget-me landing between the chat response and that write produces a row whose
  session is already gone — unreachable by both subject-scoped deletes. Found during
  DEV verification, not by reasoning. The nightly orphan sweep is the guarantee, so the
  residue can persist up to ~24h after a deletion request. Closing the window fully
  would mean making the audit write synchronous or having it re-check the session, both
  of which put work back on the chat hot path.
- **E2E `legal.spec.ts` full-cycle test had been failing since v1.70.0.** Spec 040 made
  chat consent explicit (428 without it) and the test was never updated; nothing runs
  E2E in CI, so it went unnoticed for 20 minor versions. Fixed here — it is the test
  that exercises the forget-me path this spec repairs.
