# Tasks 055

## Phase 0 — operator gate (own release)
- [x] T001 Verify whether the JWT filter populates `SecurityContext` on `/api/public/**`
- [x] T002 `PublicChatController`: `isOperator(slug)`; strip test fields for non-operators on `/messages` and `/messages/stream`
- [x] T003 Controller tests: anonymous / owner / other-tenant user / admin
- [x] T004 Frontend: send `Authorization` on chat calls when logged in; console only for owner
- [x] T005 Harness: `run.py`, `dev_replay.py`, `054/multi_turn.py` log in and send the token
- [x] T006 Update playbook §6 (gap closed); release, DEV, smoke, PROD — in PROD with v1.95.2 on 2026-11-21

## Phase 1 — sidecar (DEV)
- [ ] T010 [P] `src/others/guard/` Dockerfile + FastAPI app, pinned versions, weights baked in
- [ ] T011 [P] Backends: prompt-guard-2-22m, prompt-guard-2-86m, safe-laya, sentinel-laya-multilingual
- [ ] T012 DEV compose service on 172.19, mem 2 GiB, no host port
- [ ] T013 Measure p50/p95 per model on the host

## Phase 2 — integration (Playground)
- [ ] T020 `ChatRequest.classifierGuard` (operator-only)
- [ ] T021 `GuardClassifierClient` + config (`app.guard.*`, disabled in PROD)
- [ ] T022 `ChatService`: parallel input check, output check, join with timeout
- [ ] T023 `RagTrace`/`RagTraceDto` verdicts, stage events, warnings
- [ ] T024 Frontend toggle + `ChatTraceConsole` row + i18n
- [ ] T025 Unit tests: verdict mapping, timeout ⇒ `unavailable`, sidecar down does not break chat
- [ ] T026 Latency check SC2 on DEV

## Phase 3 — dataset + benchmark
- [ ] T030 `dataset/build.py` (public seeds pinned, PT-BR translation/generation, obfuscation mutators)
- [ ] T031 Frozen holdout: ~1 500 benign + ~865 attacks per language
- [ ] T032 Output-judge seed from `052/results.jsonl` + synthetic pairs
- [ ] T033 PROD suspicious messages: label in vault only (counts in git)
- [ ] T034 `bench.py` + `bench.md` (recall at FPR 1%, per language) — run `data-exposure-review` before commit

## Phase 4 — fine-tune
- [ ] T040 Kaggle/Colab LoRA notebook on `laya-multilingual` + temperature recalibration
- [ ] T041 New sidecar tag with the checkpoint; re-run bench; hard-example loop
