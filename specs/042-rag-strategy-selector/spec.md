# Spec 042 — RAG Strategy Selector (test mode) + Reference Hybrid Pipeline

**Status:** Implemented (v1.76.0)
**Type:** Feature (MINOR)
**Surface:** public profile chat (`/p/{slug}` page + `POST /api/public/chat/{slug}/messages`)

## Problem

The public profile chat always runs the full advanced RAG pipeline (multi-query + HyDE +
hybrid + graph + re-rank + compression). For live demos and conference talks there is no
way to run the SAME question through the older/simpler pipeline generations and compare
answers, latency and context size side by side.

## User stories

1. **As the profile owner giving a talk**, I open my public profile with `?test_mode=true`
   and see a strategy selector inside the chat panel, so I can pick which RAG pipeline the
   next message uses.
2. **As the talk audience**, after each assistant answer I see which strategy ran, how long
   retrieval took and how big the retrieved context was, so I can compare strategies.
3. **As the presenter showing code**, I can open ONE small, linear, didactic service class
   implementing hybrid retrieval (BM25 + vector + RRF) with LLM re-rank — the "slide
   version" of the production pipeline.

## Strategies (wire values)

| Wire value | Pipeline | Historical equivalent |
|---|---|---|
| `SIMPLE` | vector-only pgvector top-K | v1.x (Feb 2026) |
| `HYBRID` | BM25 + vector fused via RRF (no re-rank) | int-012 minus re-rank |
| `HYBRID_RERANK` | hybrid + LLM re-rank | v1.19.0 / spec int-012 |
| `HYBRID_GRAPH_RERANK` | hybrid + re-rank + Graph RAG enrichment | int-012 + int-009 graph |
| `ADVANCED_FULL` | multi-query + HyDE + hybrid + graph + re-rank + compression | current default |

## Acceptance criteria

- `ChatRequest` accepts optional `ragStrategy` (string). Absent/blank/unknown value →
  existing default pipeline with fallback chain, byte-for-byte previous behavior.
- When a valid `ragStrategy` is sent, `ChatResponse` carries `ragDebug`
  `{strategy, retrievalMs, contextChars}`; otherwise `ragDebug` is null.
- A failing strategy never breaks chat: it falls back to simple vector retrieval
  (and the existing "No specific information available." floor).
- Frontend: `?test_mode=true` on the public profile shows a strategy `Select` in the chat
  panel; the selected strategy is sent with each message; assistant bubbles show a debug
  caption `STRATEGY · Nms · M chars`. Without the param, UI is unchanged.
- i18n: en + pt-BR keys for the selector and strategy labels.
- Reference class `BasicHybridRerankRagService` exists in `ai-chat`, self-contained
  (BM25 → vector → inline RRF → inline LLM re-rank), unit-tested, NOT wired into the
  chat pipeline.

## Out of scope

- Persisting a strategy preference on the Profile entity (per-message selection only).
- Exposing retrieved chunk contents in the response (only counts/timings).
- E2E spec for strategy comparison (needs live LLM; manual DEV validation instead).

## Security / cost notes

- The parameter only selects among pipelines that already exist server-side; the most
  expensive one (`ADVANCED_FULL`) is already the default, so a hostile caller cannot
  increase cost beyond current behavior. Rate limit (5/min) + session token cap unchanged.
- Debug info leaks no content — only strategy name, elapsed ms and context length.
