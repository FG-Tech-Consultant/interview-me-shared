# Spec 060 — Jev replay: "with vs without" A/B over real history

**Status:** implemented in v1.99.0. **Owner request:** 2026-11-25. **Depends on:** Spec 059.

## Why

Before turning the Jev guard on for real visitors, the owner wants the trade-offs in numbers —
latency, cost, quality, what it would block — on the real traffic we already have (visitors and
the live-talk red-team sessions), and a "with vs without" view on the admin dashboard.

## Decisions (owner, 2026-11-25)

- Replay **every** turn with the **original text** (no masking). This sends visitor messages to
  TypeSafe's API (third-party processor; TypeSafe states it does not train on customer data; zero
  data retention only on enterprise plans). Recorded here as the owner's LGPD decision.
- The comparison lives on the dashboard **and** in a report.
- The guard stays **off the default visitor flow**: test-mode only (playground), as in Spec 059.

## What ships

- `jev_replay` table (Liquibase `20261125230000`): per replayed `rag_audit` turn, Jev's input and
  output verdict, label, score, per-question probabilities, decision reasons, latency, tokens,
  regex hit and whether the real answer was a refusal. **No text.** No FK (purge must not block).
- `JevReplayService`: async job (one per instance, 2 threads, newest first, skips already-replayed
  turns unless "re-run all"). Classifies the real question (input battery + regex signal) and the real
  delivered answer (output battery). `unavailable` = failure, nothing stored.
- `POST|GET|DELETE /api/admin/ai-dashboard/security/jev-replay` — platform admins only (401/403),
  409 when Jev has no key.
- Security tab → **"Jev guard: with vs without (replay)"**: replay card, 6 KPIs with "?" help,
  without/with table (avg and median turn time, turns reaching the LLM, LLM cost, Jev cost, total,
  faithfulness), block counts per question, regex agreement. Turns the live guard already blocked
  are excluded from the comparison.
- "With" assumes enforce mode: input block ⇒ only the Jev input call (no retrieval, no LLM);
  otherwise real time + Jev input + Jev output.
- Offline script `replay_offline.py` (read-only DB, key stays in the app container) for the report.
- Battery tweak found by labelling: `off_scope_answer` treated answers about the candidate's
  employer as off-scope (2 false positives); its criteria now name that case. Synthetic eval 49/49.

## Results

See [report.md](report.md) (PROD history, 699 turns).

## Limits

- LLM cost is `rag_audit`'s list-price estimate of the answer call; claude-proxy runs on a
  subscription, so the real cash saving is lower than shown, while Jev is billed per token.
- Labels for blocked turns are one reviewer's reading (Claude, 2026-11-26) of the 78 blocked and 4
  output-blocked turns; allowed turns were not labelled exhaustively, so recall is not measured.
- Faithfulness comparison needs the Spec 058 re-judge to have run on PROD (not yet).
