# Spec 050 — Technical plan

## Module map

| Module | Change |
|--------|--------|
| `ai-chat` | `eval/` package (evaluator, judge, scores), `PromptHash`, config, entity columns, telemetry filter, repository queries |
| `backend` | forget-me deletes, retention scheduler, eval runner + dataset, admin controller, prompt-hash wiring in `ChatService` |
| `sboot` | 3 Liquibase migrations, bundled `eval/golden-dataset.json` |
| `frontend` | `ForgetMeResponse.deletedRagAudits` type only |

## Item 1 — forget-me + retention

`ForgetMeRepository` gains two native deletes. Ordering matters:
`deleteRagAuditBySessionTokens` resolves session ids through a subquery on
`chat_session`, so it must run **before** `deleteChatSessionsBySessionTokens`. Reversing
them silently deletes nothing — covered by an `InOrder` test rather than a comment.

`deleteVisitorFamily` returns a `VisitorPurge(visitors, ragAudits)` record instead of an
int, so both counts propagate.

`ForgetMeResult` gains `deletedRagAudits` with a 6-arg compat constructor, so existing
call sites and the frontend contract keep working.

**Retention:** `RagAuditPurgeScheduler` at 04:20 UTC (20 min after the oauth2 purge, to
avoid contending for the same IO window). Batched deletes via `TransactionTemplate` with
`PROPAGATION_REQUIRES_NEW` — **not** `@Transactional`, because `purgeNow()` calls the
batch itself and self-invocation never crosses the Spring proxy (the same trap
`LlmUsageTrackingService`'s javadoc documents). Capped at 200 batches/run so a runaway
backlog cannot spin the scheduler thread all night.

**Indexes:** the purge filters on bare `created_at` across all tenants, and every
existing index leads with `tenant_id`. Added `idx_rag_audit_created_at`, plus
`session_id` and `visitor_id` indexes for the forget-me deletes.

## Item 2 — RAGAS_EVAL request kind

`completeWithRequest` → `completeWithRequestAudited(tenantId, null, REQUEST_KIND, …)`.

Exclusion happens in `LlmTelemetryRepository.predicates()`, which every telemetry query
shares. `TelemetryFilter.excludeEvalTraffic()` is true by default and false when the
caller explicitly filters on `RAGAS_EVAL` (asking for it is a request to see it). The
constant is duplicated as a literal in the DTO package to avoid a service-layer
dependency, with a test asserting the two stay equal.

The per-request-kind rollups already `GROUP BY request_kind`, so eval shows as its own
line there with no change.

## Item 3 — prompt hash

**Hash the template, never the rendered prompt.** A rendered chat prompt embeds the
candidate profile and retrieved context, so it is unique per request — hashing it would
give every row its own value and group nothing.

- Chat: `sha256(rag-instructions.json)[0..12]`, computed once in `@PostConstruct`.
- Slot prompts: `AiPromptResolverService.resolveWithHash()` hashes the resolved text,
  which covers tenant overrides for free.

A content hash rather than a manual version constant, because manual bumps depend on
discipline nobody sustains — `SalaryPrompts.PROMPT_VERSION` is the proof, it exists and
only ever reached a cache key.

**Transport:** `LlmUsageContext.Scope` gains `promptHash` plus a `stampPromptHash()`
mutator. The scope opens at the top of the turn but the prompt is assembled after
retrieval, so it cannot be a constructor argument. Reuses the Spec 049 thread-local
rather than threading a parameter through six router overloads.

**Read path:** `RagAuditRepository.aggregateByPromptHash` returns the same aggregates
grouped by revision, with `firstSeen`/`lastSeen` bounding when each was live. NULL
hashes are excluded rather than bucketed as 'unknown' — averaging an unknown mix of
revisions produces a number that looks comparable and is not.

## Item 6 — real RAGAS

| Metric | Method | Calls | Needs ground truth |
|--------|--------|-------|--------------------|
| faithfulness | decompose answer into atomic claims → entail each against context | 2 | no |
| answerRelevancy | reverse-generate questions → embed → mean cosine | 1 + embeddings | no |
| contextPrecision | rank-weighted usefulness per retrieved chunk | 1 | yes |
| contextRecall | share of ground-truth claims the context covers | 1 | yes |

Design decisions worth stating:

- **Null ≠ zero.** Every metric returns null when unmeasurable. Recording 0.0 for a
  judge failure is indistinguishable from a real quality collapse and drags every
  dashboard average toward the floor.
- **An answer with no claims is unmeasured, not perfect.** Scoring a refusal 1.0 would
  let a pipeline that refuses everything report ideal faithfulness.
- **Missing verdicts count as unsupported.** An incomplete grading must not be able to
  raise the score by shrinking the denominator.
- **JSON, not regex.** Judge replies parse as JSON with a balanced-brace scan that
  tolerates fences, surrounding prose, and braces inside strings.
- **Sampling.** Real metrics cost 2–3 calls where the vibe check cost 1.
  `ai.eval.sampling-rate` defaults to 1.0 (preserving pre-050 coverage) and exists to be
  lowered once traffic makes that expensive.
- **Separate judge.** `ai.eval.judge-provider` / `judge-model` pin a grader different
  from the generator.

**Column strategy:** `faithfulness` keeps its name with a better method (values across
the boundary are not comparable — group by `judge_model`). `relevance` now holds answer
relevancy, kept rather than renamed so existing dashboards resolve. `groundedness` is
deprecated and no longer written; it had no RAGAS counterpart. New columns:
`context_precision`, `context_recall`, `claims_total`, `claims_supported`, `judge_model`.

## Item 5 — golden dataset + runner

**Server-side, not a test-only harness.** Measuring retrieval requires retrieval, so
`RagEvalRunner` drives the real `ChatService` — same prompt, guardrails, retrieval and
model — and grades the result. Reference answers also stay inside the deployment that
owns the profile data.

Isolation: `freshContext=true` and no session token, so cases cannot contaminate each
other through history; `debug=true` to get the trace with retrieved passages.

**Two case kinds.** GUARDRAIL cases are profile-independent (off-topic, injection,
personal data, negotiation position, false premise) and ship usable as-is — asserted with
cheap deterministic substring checks and no judge call. GROUNDED cases need a reference
answer and ship as `REPLACE ME` templates, skipped loudly at runtime.

Two test layers: deterministic metric tests with a stubbed judge (arithmetic, degradation,
parsing) run in the normal suite; the runner itself is on-demand via
`POST /api/admin/rag-eval/run`.

## Risks

| Risk | Mitigation |
|------|------------|
| Real metrics triple eval cost | `sampling-rate`, and eval is now excluded from spend reporting so the increase is visible in its own line |
| Purge deletes data an operator wanted | `retention-days` configurable, ≤ 0 disables, batched + logged with counts |
| Judge grades its own output | `judge-provider` / `judge-model`; `judge_model` persisted so a swap is visible |
| Eval endpoint writes real chat rows | Documented on the controller; ADMIN-only; not scheduled |
