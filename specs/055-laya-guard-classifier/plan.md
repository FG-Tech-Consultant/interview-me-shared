# Plan 055 — guard classifier sidecar

## Phase 0 — operator gate (ships alone, PATCH, before anything else)
- `PublicChatController` (`/messages` and `/messages/stream`): compute `operator` = the JWT in
  the request belongs to the owner of `{slug}` or an admin. `/api/public/**` is `permitAll`, so
  first verify the JWT filter still populates the `SecurityContext` when a token is present;
  if it does not, parse the bearer explicitly in the controller.
- When not operator: rebuild the `ChatRequest` with `debug=false`, `ragStrategy=null`,
  `disabledGuardrails=null`, `experimentalGuardrail=null`, retrieval toggles off,
  `classifierGuard=false`. `/messages/stream` keeps answering `not_test_mode` for non-operators.
- Frontend: `chatApi.sendMessageStream` and `sendMessage` send `Authorization` when the user is
  logged in; `?test_mode=true` shows the console only to the logged-in owner.
- Spec 052 harness (`run.py`, `dev_replay.py`, `054/multi_turn.py`) logs in as the DEV tenant
  owner and sends the token (state.json already has the tenant).
- Tests: controller tests for anonymous vs owner vs other tenant's user; E2E on DEV.

## Phase 1 — sidecar (DEV only)
- `src/others/guard/`: `Dockerfile` (python pinned, e.g. `python:3.12.7-slim`), `app.py`
  (FastAPI), `requirements.txt` with exact versions, model weights downloaded at build into the
  image (no runtime HF access), `compose` service `interview-me-dev-guard` on 172.19, no host port.
- Contract:
  `POST /v1/classify {side: "input"|"output", text, question?}` →
  `{label, score, threshold, flagged, model, ms}`. `GET /health`.
- `GUARD_MODEL` env picks the backend: `prompt-guard-2-22m`, `prompt-guard-2-86m`, `safe-laya`,
  `sentinel-laya-multilingual`, `laya-ft-<ver>`. Output side returns `unsupported` for input-only
  models.
- Memory limit 2 GiB, CPU limit 2 — measure p50/p95 on the host.

## Phase 2 — app integration (Playground only)
- `ChatRequest.classifierGuard` (boolean, operator-only per Phase 0).
- `ai-chat`: `GuardClassifierClient` (RestClient, connect 300 ms / read 1 s), config
  `app.guard.url`, `app.guard.enabled` (false in PROD profile).
- `ChatService`: if `classifierGuard`, submit input classification on `taskExecutor` before
  retrieval; after the LLM answer submit output classification with `(question, answer)`; join
  both in `fillFinalTrace` with timeout → `unavailable`.
- `RagTrace.setGuardVerdict(side, verdict)` + `RagTraceDto.guard`; stage events
  `guardInput` / `guardOutput`; warning `guardFlagged:<side>`.
- Frontend: toggle in the test-mode panel; verdict row in `ChatTraceConsole.tsx`; i18n en + pt-BR.
- Verdicts also stored in `rag_audit.trace` (already jsonb, no migration).

## Phase 3 — dataset + benchmark
- `specs/055-…/dataset/build.py`: pulls the public seeds by pinned revision, translates/generates
  PT-BR, applies obfuscation mutators, writes `train/` and frozen `holdout/` (synthetic +
  public only — committed). PROD-derived labels live in the vault, never in git.
- `bench.py`: runs every `GUARD_MODEL` on the holdout through the sidecar; outputs recall at
  FPR 1% per language + confusion matrices → `bench.md`.
- Output judge seed from `052/results.jsonl`, labels from §"Output judge labels".

## Phase 4 — fine-tune (off-host)
- Kaggle/Colab notebook (2×T4): LoRA on `laya-multilingual`, temperature recalibration, export;
  checkpoint copied into the sidecar image as a new pinned tag.
- Feed holdout FP/FN back as hard examples; repeat until SC3 target is met or LAYA loses to PG2
  (then keep PG2 for input and LAYA only for output).

## Risks
- LAYA weak on PT-BR and on input detection (31% recall in a third-party test) — mitigated by PG2
  baseline in the same benchmark.
- 2 GiB more RAM on a host with ~7 GiB free.
- Phase 0 changes the harness: run it once green before Phase 2.
