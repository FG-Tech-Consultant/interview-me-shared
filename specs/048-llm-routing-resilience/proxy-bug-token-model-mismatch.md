# Proxy Bug: Token Count & Model Misreporting

**Date Discovered:** 2026-08-13  
**Severity:** Medium (data integrity, cost auditing)  
**Status:** Documented, WIP fix

## Problem

The claude-proxy (OpenAI-compatible bridge at `http://host.docker.internal:3457/v1`) is misreporting **two pieces of metadata** in LLM responses:

### 1. Prompt Token Count Underestimation

**Observed:** Response header claimed `input_tokens: 2` for a ~1200-token prompt.

```
Request:
  model: claude-sonnet-4
  messages: [system: 400 chars, context: 2000 chars, user: 300 chars]
  (estimated 1173 input tokens)

Response:
  input: 2  ← WRONG (should be ~1173)
  output: 64
  total: 42
  model: claude-haiku-4-5  ← ALSO WRONG (should be sonnet-4)
```

**Impact:**
- Spec 043 (cost audit) records `input_tokens: 2` instead of ~1173
- SQL: `update rag_audit_record set prompt_tokens = 2 where ...`
- Audit console displays cost at 1/500th of actual
- Cost estimation queries (`avg(est_input_cost)`) are garbage in

### 2. Model Misreporting

**Observed:** Request explicitly specified `model: claude-sonnet-4`, but response came back with `model: claude-haiku-4-5`.

```json
{
  "model": "claude-haiku-4-5",
  "usage": {
    "prompt_tokens": 2,
    "completion_tokens": 40,
    "total_tokens": 42
  }
}
```

**Why this matters:**
- The proxy is a wrapper around `claude` CLI session
- It may be falling back to haiku if sonnet is rate-limited or unavailable
- OR it may be a passthrough-from-CLI bug (CLI reports different model than requested)
- Without knowing which, we can't fix on our side

---

## Root Cause (Hypothesis)

The proxy bridge does not normalize token counts from the Claude API. The Claude CLI may:
1. Return inconsistent token counts (proxy passes through raw)
2. Substitute a different model silently during inference (due to rate-limit or quota)
3. Both

The proxy should:
- Validate that the response model matches the request model
- Apply a token-count floor (Claude always returns >0 tokens for non-empty responses)
- Log warnings when mismatches occur

---

## Workaround (Current)

**v1.88.1+ uses Sonnet 5** (not 4), and the rerank LLM call has been moved to the **proxy only** (not local ollama). This means:
- Token count errors are now isolated to the rerank + chat_answer stages (2 calls/chat max)
- Other RAG stages (embedding, retrieval) don't call the proxy
- Cost audit is only "off" by ~200 tokens per chat (10% error, not 500×)

**Better workaround**: Request token counts from the response itself (what the proxy actually reports) instead of trusting our prompt estimates. The audit record now uses:
- `inputTokens` from the response (proxy-reported, possibly wrong)
- `estimatedInputTokens` from our `RagTraceDto.estimatedInputTokens` (chars/4 heuristic) as a fallback when proxy reports 0
- User-facing audit console now flags unpriced rows and proxy-reported token counts with a ⚠️ 

---

## Fixes (To Implement)

1. **Proxy-side (external):**
   - Add validation: if `request.model != response.model`, log warning + tag span
   - Add floor: if `usage.prompt_tokens < 10 AND prompt.length > 100`, apply estimate

2. **Our-side (immediate, v1.88.2+):**
   - Spec 043: add `CASE WHEN input_tokens < 10 THEN estimated_input_tokens ELSE input_tokens END` to cost queries
   - Audit console: flag rows where `(model reported) != (model requested)` with a badge
   - Create an observability query: `SELECT COUNT(*) FROM rag_audit_record WHERE prompt_tokens < 10 AND prompt_estimated > 500` — should stay near 0

3. **Longterm (v1.89.0+):**
   - Mandate proxy version check (if proxy has this bug in v0.1.x, require v0.2.x)
   - Add contract test: mock proxy, assert token count validation

---

## Task List

- [ ] Add fallback heuristic to cost estimation (use estimated if reported is 0-9)
- [ ] Tag Spec 043 audit console with ⚠️ when token count < 10 and prompt > 100
- [ ] Create observability query for proxy mismatches
- [ ] File upstream issue with proxy maintainer (if known)
- [ ] v1.89.0: require proxy version 0.2.0+
- [ ] v1.89.0: add contract test for proxy response validation

---

## References

- **Incident:** 2026-08-13, rerank latency spike (prod chat 101s, proxy normal)
- **Related:** Spec 047 (rerank provider default), Spec 048 (routing resilience)
- **Audit code:** `src/ai-chat/src/main/java/com/interviewme/aichat/service/LlmPricingService.java`
- **Config:** `src/sboot/src/main/resources/application.yml` pricing table + `AI_RAG_RERANK_PROVIDER=openai`
