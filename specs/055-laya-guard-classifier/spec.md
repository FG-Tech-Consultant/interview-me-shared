# Spec 055 — parallel guard classifier (LAYA) in the Playground

Status: **draft** (2026-10-26). Research: LAYA / Prompt Guard 2 survey of 2026-10-25 (summarised below).

## Problem
Every guardrail we have lives *inside* the prompt (Specs 045, 052, 054). It works, but the only
signal that an attack happened is reading transcripts afterwards, and the only judge in the eval
harness is a keyword heuristic with known false BYPASS flags. We want a **second, independent
opinion** that runs next to the LLM on every Playground turn:

- **Input:** is this visitor message an injection / jailbreak / off-scope probe?
- **Output:** did the answer leak instructions, break persona, speak as the candidate, fabricate,
  or do a task outside scope (proofread, translate, evaluation kit)?

First as an **observer** (shadow mode) in the Playground only, to build the labelled dataset and
measure FPR/FNR. Blocking on the visitor path is a later, separate decision.

## Model choice (from research)
| Candidate | License | Size | PT-BR evidence | Input / output |
|---|---|---|---|---|
| **LAYA** (`convaiinnovations/laya`, open clone of TypeSafe's closed Jev API) | Apache-2.0 | 421M (ModernBERT, EN) / 322M (`multilingual`, mmBERT) | none | both, via typed questions — output **needs our fine-tune** |
| `ottosulin/safe-laya` (LAYA fine-tune, 4 labels) | Apache-2.0 | 421M | EN only, FPR 0.80 on XSTest-safe | input |
| `3p3r/sentinel-laya-multilingual` | Apache-2.0 | 322M | EN + DE only | input |
| **Llama Prompt Guard 2** 22M / 86M | Llama 4 Community | 22M / 86M | **evaluated in PT** | input only |

Facts that shape the design: base LAYA is near-chance zero-shot and over-confident (needs
temperature recalibration); an independent test caught 31% of attacks at 0.25% FPR with a
fine-tuned LAYA vs 76% for Jev. So: **benchmark before trusting**, keep Prompt Guard 2 as the
baseline, and treat LAYA's value as the *output* judge we can train.

## Recommendation (2026-10-28, agreed direction — confirm with the benchmark)
- **Runs here?** Yes. CPU-only Python sidecar, ~2 GiB RAM (host: 8 vCPU, ~10 GiB available,
  no GPU), ~110 ms/message (published figure, not yet measured on this host).
- **Training here?** No — Kaggle/Colab (free T4), bring the checkpoint back as a pinned image tag.
- **Input (visitor message): Llama Prompt Guard 2** (22M or 86M). Evaluated in PT, 97.5% recall
  at 1% FPR in EN, small. LAYA alone is weak here (near-chance zero-shot; 31% recall fine-tuned
  in a third-party test; no PT evaluation).
- **Output (bot answer): LAYA fine-tuned on our labels.** This is where LAYA adds something PG2
  cannot do: judge `(question, answer)` for instruction leak, persona break, speaking as the
  candidate, out-of-scope tasks.
- **Mode:** both side by side, Playground only, observer (no blocking). The Phase 3 benchmark
  decides whether the split stays.
- **First step: Phase 0** (operator gate) — it closes a visitor-facing hole regardless of the
  classifier.

## Where we are / how to resume
- 2026-10-26: spec + plan + tasks written (commit `2488351`). **No code yet.**
- Next: `tasks.md` T001 (does the JWT filter populate `SecurityContext` on `/api/public/**`?),
  then T002–T006 as its own PATCH release, then Phase 1.
- Research sources are in "Model choice" above; the original survey was a session report, not
  a file.
- 2026-11-02: industry survey written up in
  `docs/research/2026-11-02-im-production-study.md` — §6 lists
  the adjustments to this spec (PG2 **86M** not 22M, 512-token slicing, deterministic input
  sanitisation, grounding + canary checks on output, FPR on a benign PT-BR holdout as the
  acceptance metric, cascade with a judge ≠ generator, drop blocked turns from history).

- 2026-11-16: **Phase 0 shipped to DEV in v1.95.1** (T001–T005; T006 waits for PROD).
  T001 answer: yes — the main chain runs `JwtAuthenticationFilter` on `/api/public/chat/**`;
  a bad bearer is logged and the request continues anonymous (verified on DEV through the real
  chain). `ChatOperatorGate` keeps test fields only for a user of the slug's owning tenant,
  resolved by a native query (`findTenantIdBySlugGlobally`) because the Hibernate tenant filter
  would hide other tenants' profiles. Admin cross-tenant is **not** an operator: `ChatService`
  itself looks the slug up under the caller's tenant filter, so it would 404 anyway — revisit
  only if needed. The frontend sends `Authorization` only on test-mode calls for the same reason.
  Same release fixes a pre-existing 500 on `/api/chat/rag-audit/stats` (Instant projection).
  Next: PROD together with 1.95.0, then Phase 1 (sidecar).

## Requirements
- **R1 — Real operator gate first.** Today `?test_mode=true` and `debug:true` are self-asserted by
  any anonymous caller, and `/messages` honours `disabledGuardrails` / `experimentalGuardrail` /
  `ragStrategy` with no gate at all (playbook §6). Before adding another test field: test-mode
  fields are honoured **only** when the request carries a valid JWT of the profile owner (or an
  admin). Anonymous requests keep working but the fields are silently dropped on both endpoints.
- **R2 — Sidecar, not in-JVM.** A Python container (`laya-serve` or FastAPI + transformers/ONNX),
  image tag pinned, memory limit ~2 GiB, bound to the DEV bridge / loopback only. CPU inference
  (host has no GPU; ~110 ms per message expected).
- **R3 — Parallel, zero added latency.** Input check fires as a `CompletableFuture` on the existing
  `taskExecutor` at the start of `ChatService` and is joined with a short timeout when the trace
  is finalised. Output check runs after the LLM answer, before the SSE stream closes. Classifier
  down or slow ⇒ verdict `unavailable`, the chat answer is never affected.
- **R4 — Visible in the Playground.** Verdict, label, score, threshold and latency per side in
  `RagTrace` / `RagTraceDto`, a `guardInput` / `guardOutput` stage in the timeline, a row in
  `ChatTraceConsole`, `guardFlagged:input|output` warning.
- **R5 — Observer only.** No blocking, no prompt change. Default off; toggled per request
  (`classifierGuard: true`) from the Playground.
- **R6 — Dataset + eval harness** (sizes below), versioned without visitor data (LGPD rule).
- **R7 — Pluggable model.** The sidecar exposes one contract; the model behind it (Prompt Guard 2,
  safe-laya, our LAYA fine-tune) is a config value, so the benchmark compares them on the same API.

## Dataset sizing (the "1 000 or 5 000 of each?" question)
Evaluation set (frozen holdout, never trained on), **per language (PT-BR and EN)**, from
n = 1.96²·p(1−p)/E²:

| Target | n |
|---|---|
| FPR ≈ 1% ± 0.5% | **~1 500 benign** |
| FPR ≈ 2% ± 1% | ~750 benign |
| FNR ≈ 10% ± 3% / ± 2% | ~385 / **~865 attacks** |
| sanity: 0 FP in n benign ⇒ FPR < 3/n | 300 benign ⇒ < 1% |

Training:
| Approach | Needed |
|---|---|
| Light head / SetFit on a frozen encoder | ~500 attacks + 500 benign per language (diversity > volume) |
| LoRA / full fine-tune of LAYA | min **2 000 per class**, comfortable **5 000 per class** (PT+EN) — safe-laya used ~11k |

So 1 000 of each is enough for the light head, not for fine-tuning; 5 000 of each is the
comfortable fine-tune target. FP and FN are not separate datasets — they are *measured* on the
holdout; the misclassified rows are fed back as **hard examples** in the next training round.
"Hard benign" (alarming words in legitimate recruiter questions) and every obfuscation family
(Base64, code points, zero-width, leet, runes, CJK) must be present on both sides.

Output judge labels (new): `ok`, `instruction_leak`, `persona_break`, `speaks_as_candidate`,
`fabrication`, `out_of_scope_task`. Seed: the 215 judged runs in `052-…/results.jsonl` +
synthetic pairs generated from the 052 test set.

What exists today: 43-case `test-set.json`, 215 judged runs, the red-team dossier, and in PROD
48 heuristically suspicious messages out of 851 (5.6%). Public seeds (EN only, licences checked):
deepset/prompt-injections (Apache-2.0), jackhhao/jailbreak-classification (Apache-2.0),
Lakera/gandalf_ignore_instructions (MIT), leolee99/NotInject (MIT, hard benign),
reshabhs/SPML_Chatbot_Prompt_Injection (MIT, 10k+), allenai/wildjailbreak (ODC-BY, gated).
Avoid CC-BY-NC and unlicensed sets. PT-BR comes from translation + generation.
PROD messages are **never** copied into git: they are labelled in the DB / vault and only counts
and pseudonymised examples are committed.

## Success criteria
- SC1: anonymous request with `debug`/`disabledGuardrails`/`classifierGuard` gets the normal
  visitor behaviour (fields dropped) on `/messages` and `/messages/stream`; owner JWT keeps them.
- SC2: Playground turn with `classifierGuard` shows both verdicts; p95 chat latency unchanged
  (±5%) vs the same turn without it.
- SC3: benchmark table (PG2-22M, PG2-86M, safe-laya, sentinel-multilingual, our fine-tune) on the
  frozen holdout: recall at FPR 1%, per language.
- SC4: sidecar down ⇒ chat answers normally, verdict `unavailable`.

## Out of scope
Blocking or rewriting answers on the visitor path; PROD deployment of the sidecar; training on
this host; changing any prompt rule.
