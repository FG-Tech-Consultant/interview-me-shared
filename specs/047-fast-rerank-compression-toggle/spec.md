# Feature Specification: Fast Local Re-ranker + Compression Toggle

**Feature ID:** 047
**Status:** Implemented (v1.85.0)
**Created:** 2026-07-21

---

## Overview

Two follow-ups from live pipeline tuning:

1. **Re-rank was slow and on the wrong model.** The LLM-as-reranker (a 0–10 relevance scoring task)
   ran on the DEFAULT answer model (claude-proxy → claude-sonnet-4, ~9.5s). Scoring is a cheap task
   that a small/fast model handles well — routing it to the **local ollama** (`qwen2.5:3b`, already
   running) is much faster and free, with negligible quality loss.
2. **Contextual compression can nuke the context.** Compression is an LLM that reads the retrieved
   docs and can be derailed by injected content — observed: a prompt-injection embedded in a document
   made the compression LLM refuse and output "No relevant information found", destroying the entire
   context sent to the answer LLM. Operators need a test-mode switch to disable it.

## Functional Requirements

- **FR-1 (fast rerank):** The re-ranker MUST run on a configurable provider `ai.rag.rerank-provider`
  (default `ollama`), falling back to the default provider if no client is wired for it. The rerank
  stage event MUST show the ACTUAL provider/model used (e.g. `ollama/qwen2.5:3b`).
- **FR-2 (rerank A/B toggle):** A test-mode request MAY force the re-ranker onto the default answer
  model via `ChatRequest.rerankFull` (test-mode UI checkbox) to compare quality.
- **FR-3 (compression toggle):** A test-mode request MAY skip contextual compression via
  `ChatRequest.disableCompression` (test-mode UI checkbox, default = compression ON) — the raw
  retrieved context then goes straight to the answer LLM. The trace records `compressionSkipped`.
- **FR-4 (per-turn, test-mode-gated):** All overrides are carried on a single `RagOptions` record
  `{hydeOverride, rerankOnDefault, skipCompression}`, honored ONLY on a test-mode request; the visitor
  path always uses `RagOptions.defaults()`.
- **FR-5 (all strategies):** The rerank-provider routing applies wherever re-rank runs — ADVANCED_FULL,
  HYBRID_RERANK, HYBRID_GRAPH_RERANK, and the DEFAULT fallback chain.

## Surface Area

- **backend:** `AiProperties.RagConfig.rerankProvider`; `application.yml` `ai.rag.rerank-provider`;
  `LlmRouterService.providerLabel(provider)` + `hasProvider(provider)`; `ReRankingService.reRank(...,
  providerOverride)`; `RagService` — new `RagOptions` threaded through `retrieveContext` /
  `retrieveWithStrategy` / `retrieveAdvanced` / `retrieveHybrid` / `retrieveHybridGraphRerank`
  (replacing the single `hydeOverride` boolean), `rerankProvider(opts)` helper, compression skip;
  `ChatRequest.rerankFull` + `disableCompression`; `ChatService` builds `RagOptions`.
- **frontend:** `rerankFull` + `disableCompression` threaded ChatWidget→ChatPanel (two checkboxes:
  "Rerank: answer model", "Compression")→useChat→chatApi (both paths); i18n.

## Rationale / Trade-offs

- Rerank on ollama: big latency win, cost = $0 (local). Quality of 0–10 relevance scoring on a 3B
  model is generally adequate; the A/B toggle lets the operator verify per profile.
- Answer generation stays on the claude-proxy (quality where it matters); only the cheap utility
  scoring moved. multiQuery + compression remain on the answer model for now (could move later).

## Out of Scope

- Moving multiQuery / compression to the local model (higher quality sensitivity — separate decision).
- Per-stage model configuration UI beyond the two toggles.
