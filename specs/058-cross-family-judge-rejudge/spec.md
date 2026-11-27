# Spec 058 — cross-family RAGAS judge + historical re-judge

Status: shipped in v1.97.0 (2026-11-25). Owner request (Fernando, 2026-11-25): turn quality scoring on and
replay every past conversation through it, to know the quality of what visitors actually got.

## What changed
- **Online judging ON** in both composes (`AI_AUDIT_RAGAS_ENABLED` default `true`), sampling 1.0.
- **Cross-family judge** (`ai.eval.cross-family`, env `AI_EVAL_CROSS_FAMILY`, default `true`): an answer written
  through `openai` (claude-proxy) is graded by `codex`, and a `codex` answer by `openai`, so no model grades
  itself. `JudgeClient.withProvider` scopes the override per thread; `judge_model` records `provider:<name>`.
- **Re-judge** of past turns: `POST /api/admin/ai-dashboard/quality/rejudge?days=90` (platform admins only),
  `GET` = progress, `DELETE` = stop. Button "Reavaliar últimos N dias" on the Quality tab.
  - Input is what was persisted: `rag_audit.question`, the context block cut out of
    `rag_audit.trace.finalPrompt.text` (CONTEXT header → FINAL SCOPE CHECK), the answer in `chat_message.content`.
    Nothing is regenerated.
  - Only turns with no score, not FAILED, with an answer; `visitorsOnly` (default) skips test-mode turns.
  - One turn at a time (`concurrency=1`): ~3–4 judge calls, ~1 min per turn on DEV. Judge calls are tagged
    `RAGAS_EVAL` and stay out of conversation cost.

## Found on the way (infra, not in this repo)
`codex exec` (codex-cli 0.163) deadlocks when 2+ runs are in flight: all of them hang until the proxy's 120 s
kill. Before the fix, every concurrent codex call from the PROD load balancer failed over to Claude after the
app's read timeout. `/usr/local/bin/codex-proxy.js` now serialises runs (`CODEX_MAX_CONCURRENT`, default 1);
backup `codex-proxy.js.bak-2026-11-25`. Note in the infra vault, 2026-11-25.

## Verification
Backend tests: RagAuditRejudgeServiceTest (4), RagAuditServiceTest (7, incl. cross-family), quality ITs green.
DEV: re-judge of 4 turns → 4 scored by `provider:codex`; smoke 5 passed.
