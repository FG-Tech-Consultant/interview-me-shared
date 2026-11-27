# Port ledger — what InterviewMe delegates to shared libraries

**Best used when:** you are about to change `com.interviewme.aichat.service.Llm*`,
`com.interviewme.aichat.kit`, bump `fhgKitVersion`, or decide whether a piece of
InterviewMe belongs in the shared kit.
**Read before editing:** [`../../AGENTS.md` → Main Project Rules → Shared library](../../AGENTS.md#main-project-rules).
**Related docs:** [`README.md`](./README.md), the kit itself at
<https://github.com/fhgomes/fhg-kit> (`io.github.fhgomes:fhg-kit-*`, pinned by
`fhgKitVersion` in `src/gradle.properties`).

One row per **port**: a seam where InterviewMe stopped owning a type or an
algorithm and now binds to the shared library through an adapter. The ledger
records what moved, where the adapter lives, and — the column that matters for
review — what is *observably* different, so that "nothing" is a claim with a
test behind it, not a hope.

Columns: **Port** (the InterviewMe seam) · **Before** (InterviewMe-owned) · **Now**
(kit type) · **Adapter** (InterviewMe code that binds the two) · **Observable
change** · **Pinned by** (the test that would fail if the claim were false).

## fhg-kit alignment — wave 1 (2026-10-25, `fhg-kit-llm` 0.1.0)

Scope: the success-only usage ledger (`llm_usage_event`, Spec 043/049/050) and the
rate-card cost estimate. Only the framework-free core of the kit is on the
classpath, as `api` of `:ai-chat` (`:backend` compiles against it). No changeSet,
no schema change, no endpoint change, no compose or deploy change. Branch
`wave/fhg-kit-llm`; version bump deferred to the release that ships it.

| Port | Before | Now | Adapter | Observable change | Pinned by |
|---|---|---|---|---|---|
| Usage event per model call | `LlmUsageTrackingService.track(...)` built the `LlmUsageEvent` entity directly from the router's arguments | one kit `AiUsageEvent` per successful call: `ModelRef(provider, model)`, `purpose = request_kind`, `AiCallOutcome.OK`, `TokenUsage.exact(input, output)` (no estimation — the service never estimated tokens; `ChatService`'s chars/4 input correction is a RAG-audit concern and stays there), `latency`, tenant/user as strings, `correlationId = chat_session_id`, attributes `source`, `sessionKind`, `turnIndex`, `promptHash` (+ `totalTokens`, see next row), `cost` = the snapshot | `LlmUsageTrackingService.toEvent(...)`; recorder wrapped in `AiUsageRecorders.safe` | **None on the row.** Same null-tenant skip, same columns, same values; `LlmUsageContext` ThreadLocal handling unchanged. Negative token counts / latency (never produced by a client) are now clamped to 0 instead of stored raw | `LlmUsageTrackingServiceTest` (every Spec 049 assertion kept, now through the real adapter; `toEvent_*` pin the event shape) |
| `total_tokens` | `response.totalTokens()` verbatim (provider total; prompt-cache attribution can make it ≠ in + out — `LlmRouterService` comment) | `TokenUsage.total()` is `input + output` by definition | the provider total rides on the event as attribute `totalTokens`; `LlmUsageEventRecorder` prefers it, falls back to `tokens.total()` | **None**: the column keeps the provider figure | `LlmUsageTrackingServiceTest.track_preservesProviderTotalTokensVerbatim`, `LlmUsageEventRecorderTest.record_providerTotalTokensWinsOverInputPlusOutput` |
| Row writer / transaction / meters | private `track` body: `REQUIRES_NEW, noRollbackFor=Throwable`, inner try/catch → WARN, `gen_ai.*` meters, `repository.save` | `AiUsageRecorder.record(event)` | `com.interviewme.aichat.kit.LlmUsageEventRecorder` (`@Component`): `toRow` mapping, same `REQUIRES_NEW, noRollbackFor=Throwable` on `record`, same three meters with the same OTel semconv tags, then `save` | **None to callers**: the INSERT still runs in its own writable tx (read-only controller paths, SQLState 25006 regression class). The swallow moved from inside the tx method to `AiUsageRecorders.safe` (WARN, event dropped) plus the service's guard around event construction (pricing included) | `LlmUsageEventRecorderTest` (`record_mapsEveryColumnOneToOne`, `record_emitsGenAiMetersExactlyAsBefore`, `record_repositoryFailure_propagatesSoThatSafeCanCatchIt`), `LlmUsageTrackingServiceTest.track_neverPropagatesAFailure`, `track_recorderFailure_isSwallowedByTheSafeWrapper` |
| Success-only | rows only for successful completions; `LlmResponseGuard.check` runs before `track` (commit 5c60dad) | the event vocabulary has `FAILED_*`/`REFUSED`/`INVALID_OUTPUT` | not used: the router still calls `track` only after the guard | **None**: a guard throw writes no row (failure rows would be a schema + semantic change) | `LlmRouterServiceRoutingTest.errorAsContent_withoutFailover_throwsFriendlyError` (`track` never called), `LlmRouterServiceFakeDecoratorTest` |
| Rate card index | `LlmPricingService.lookup`: iterate `ai.pricing` keys, exact `equalsIgnoreCase`, then `startsWith` either way | `InMemoryPriceTable` (trim + lower-case, exact id/alias match, duplicate → kit `IllegalArgumentException`) | `LlmPriceTables.from(AiProperties)` — ids verbatim, `BigDecimal.valueOf(double)` (same conversion as before), `contextWindow` kept (≤ 0 → null); kit errors re-thrown as `IllegalStateException` naming the entry | **Startup only, and loud, never silent**: a negative list price or two keys differing only in case now fail bean construction (before: negative costs / first key wins). Currency `USD`, source and `asOf=EPOCH` are kit-required provenance, never rendered | `LlmPriceTablesTest` |
| Prefix (lenient) match | part of `lookup` | the kit matches exactly, never by prefix | `PrefixFallbackPriceTable implements PriceTable`: kit exact first; on empty, the Spec 043 `startsWith` scan over `prices()` in declaration order. **Deprecated in spirit — wave 2 replaces it with `aliases` in `ai.pricing` and deletes the class** | **None**: `claude-sonnet-4` still prices `claude-sonnet-4-6`; `contextWindow(...)` follows the same path | `LlmPriceTablesTest.prefixFallback_*`, `LlmPricingServiceTest.lenientPrefixMatchesVersionedModel`, `contextWindowFollowsTheSameLookup` |
| Cost arithmetic | `BigDecimal.valueOf(tokens) × BigDecimal.valueOf(price)` at `MathContext(10, HALF_UP)`, `÷ 1e6` at MC 10, `total = in + out` on the **unrounded** parts, then each `setScale(6, HALF_UP)` | `DefaultCostEstimator`: `price × tokens ÷ 1e6` with one `HALF_UP` rounding at scale 6 per part; `total = roundedIn + roundedOut` | `LlmPricingService` holds `new DefaultCostEstimator(new PrefixFallbackPriceTable(table))`; `toDto` maps kit `CostEstimate` → Spec 043 DTO | **None for the shipped rate card** (whole-dollar prices per million: `3/15`, `5/25`, `1/5`, `0/0` — `price × tokens / 1e6` has ≤ 6 decimals, nothing rounds; `0.003702 / 0.008505 / 0.012207` for 1234/567 tokens on `claude-sonnet-5`, and a 4 rates × 13 × 13 token grid is equal `compareTo`-wise). **Documented divergence for cent-level prices** (none configured today): the parts are identical, the `total` can differ by `0.000001` because the kit sums the rounded parts where Spec 043 rounded the unrounded sum once (`0.15/0.60`, 1 in / 999 out: before `0.000600`, now `0.000599`). Kit result kept: `est_total_cost == est_input_cost + est_output_cost` now holds row by row, so `SUM(total)` equals `SUM(in) + SUM(out)`. The MC-10 intermediate rounding never bit with ≤ 4 significant digits of price and ≤ 7 of tokens | `LlmPricingServiceTest.pin_claudeSonnet5_*`, `parity_shippedRateCard_identicalToTheLastDecimal`, `parity_centLevelPrices_*`, `pin_theOneKnownDivergence_totalIsSumOfRoundedParts` |
| `priced` / `pricing_model` | `priced = !unpriced`; `pricing_model` = the **requested** model id in both branches (so it duplicated `model`) | `CostEstimate.Status`, `pricedAs` = id of the price entry applied | `priced ↔ status == ESTIMATED`; `pricing_model ↔ pricedAs`, falling back to the model id when the kit has none (`UNKNOWN_MODEL`) | **One deliberate change**: on a *prefix* match `pricing_model` now names the entry applied (`claude-sonnet-4`) instead of echoing the request (`claude-sonnet-4-6`); identical whenever the request equals a configured key (the normal case) and when unpriced. Same for the DTO's `pricingModel` seen by `RagAuditService` and `LlmTelemetryService.backfillCosts` | `LlmPricingServiceTest.lenientPrefixMatchesVersionedModel`, `LlmUsageEventRecorderTest.toRow_unknownModelCost_*` |
| Pricing public API | `estimate(String, int, int)`, `contextWindow(String)` | unchanged | — plus `estimate(ModelRef, TokenUsage)` (kit-typed, what the event carries) and `priceTable()` | **None** for `ChatService`, `LlmTelemetryService`, `RagAuditService` | `LlmTelemetryServiceTest` (unchanged), `LlmPricingServiceTest.kitEstimate_isWhatTheDtoIsDerivedFrom` |

### Deliberately NOT ported in wave 1

| Area | Why it stays |
|---|---|
| Failure rows (`FAILED_*`, `REFUSED`, `INVALID_OUTPUT`) | `llm_usage_event` is success-only by design; recording failures needs an `outcome` column (changeSet) and changes every `SUM()` the admin/me endpoints run |
| `AiUsageTracker` / `AiCallContext` / `AiCallResult` (the kit's "wrap the call for me" helper) | Would replace `LlmRouterService.invoke`'s own timing, the `FakeLlmHolder` decorator hook and the guard-before-track ordering; a wave of its own |
| `RagAuditRecord` cost columns (`ChatService` → `RagAuditService`) | Different table, different estimate (input corrected by chars/4 when the proxy under-reports); it already consumes the unchanged `LlmPricingService` DTO |
| Kit `AiUsageRecorders.logging()` as a second recorder | `LlmRouterService` already logs the call line; trivially composable later via `AiUsageRecorders.composite` |
| `fhg-kit-spring-boot-starter` | Not needed (one `@Component` recorder, one `@Service` pricing bean); keeps the module free of a second property namespace |
| `BYOK` path | `ByokAwareLlmRouter` does not exist in this tree; BYOK calls route through the same `LlmRouterService.invoke` with `LlmSource.BYOK_USER`, so they are covered |

### Follow-ups surfaced by wave 1

- **Wave 2 — aliases instead of prefixes:** add `aliases` to `ai.pricing` entries
  (`claude-sonnet-4: aliases: [claude-sonnet-4-6, ...]`) via a small
  `AiProperties.ModelPrice` extension, then delete `PrefixFallbackPriceTable`. A
  startup log of prefix hits would show which aliases are actually needed.
- `pricing_model` history: rows written before this wave carry the requested id
  on prefix matches; `LlmTelemetryService.backfillCosts` only touches unpriced rows,
  so nothing rewrites them. If the dashboard ever groups by `pricing_model`, that
  seam is visible.
- The kit's `AiUsageEvent.id` (UUID) and `occurredAt` are not persisted; a future
  `event_id` column would make cross-service correlation possible.
- `LlmUsageTrackingServiceTest` lives in `:backend` (historical); it could move to
  `:ai-chat` next to `LlmUsageEventRecorderTest`.

## fhg-kit — wave 3 (2026-11-09, `fhg-kit-llm` 0.3.0): export to the AI ledger (spec 056)

`fhgKitVersion` 0.1.0 → 0.3.0. The wave-1 adapters (`LlmUsageEventRecorder`, `LlmPriceTables`, `PrefixFallbackPriceTable`)
compile and behave unchanged: the 3-argument `TokenUsage` constructor and `TokenUsage.exact(in, out)` are kept in 0.3.0, so the
table still receives the same values. What is new is read-only and flag-gated (`interviewme.features.ai-ledger-export.enabled`,
default off): `com.interviewme.aichat.ledger` reads `llm_usage_event` and pushes it with the kit's `LedgerExporter`.

| Aspect | Decision |
|---|---|
| Event id | `ExportEventIds.stable("interviewme","llm_usage_event",id)` — answers the wave-1 follow-up "event id is not persisted" without a column |
| Outcome | always `OK` (the table is success-only; unchanged from wave 1) |
| Cache split | `0/0`: no column; prompt-cache tokens are already inside `input_tokens`. Adding the split is a new column plus a client change |
| Cost | the row's own list-price snapshot when `priced`; none otherwise |
| Never read | `prompt_hash`, `chat_session_id`, `total_tokens`, any chat text |

### Follow-up from the ledger side (2026-11-09, ai-ledger spec 007 — Codex pricing)

- Every `provider=codex` row is an estimate: the proxy returned usage 0, so `input_tokens` = chars/4 and `output_tokens` = 0,
  and `model` is the request label (`gpt-5.5`), not what ran (`gpt-6.1-sol/medium` since 2026-10-21). Measured on real calls: ~15.1k
  input tokens per call, 12,288 of them cached; ~210 output tokens for PROFILE_CHAT, ~90 for RAGAS.
- codex-proxy now adds `usage.codex_usage` (`model`, `input_tokens` incl. cached, `cached_input_tokens`, `cache_write_input_tokens`,
  `output_tokens` incl. reasoning, `reasoning_output_tokens`). The standard fields stay 0 so no client prices it by label.
- To consume it here: (a) record `codex_usage.model`, (b) persist the cache split (new column; today the export sends 0/0), (c) bypass
  `OpenAiUsage.isImplausible` when the numbers come from `codex_usage`. Without (b) the cost is ~5x too high. Tracked in `ROADMAP.md`
  "Smaller polish backlog".
- The ledger (0.4.1) prices these rows itself at OpenAI list price; calibrated estimates were DEV 3.65–5.31 USD vs 4.50 by label,
  PROD 5.33–5.87 vs 7.43.
