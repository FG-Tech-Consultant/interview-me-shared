#!/usr/bin/env bash
# E2E gate: the Playwright suite against a local stack, in one of three tiers.
#
#   e2e.sh <label> <checkout-dir> [--tier replay|live|full] [playwright args...]
#   e2e.sh <label> --running      [--tier replay|live|full] [playwright args...]
#
# Tiers (default: replay)
#   replay  EVERY spec. Model answers come from the LLM cassette (cassettes/llm.jsonl,
#           recorded from the baseline forward run), embeddings from the embedding
#           cassette: no claude-proxy call, no ollama call for a known text. Workers:
#           PARITY_E2E_WORKERS (default 4). A model request the baseline never sent is
#           a PARITY FAILURE (LLM_MISS=fail): the app gets HTTP 500 and the summary shows
#           the diff against the closest recorded request. LLM_MISS=record forwards it
#           to the claude-proxy instead and appends the answer (refreshing the cassette).
#   live    only the AI-behaviour specs (PARITY_E2E_LIVE_SPECS, default:
#           chat-guardrail-behavior rag-chat-quality guardrail-toggles beyond-work
#           visitor-chat public-chat job-fit*), forwarded to the real claude-proxy,
#           workers <= 2 (the proxy is shared with production).
#   full    every spec forwarded to the real model (how the baseline was recorded;
#           ~25 min). Output names without a tier suffix (e2e.json, e2e-summary.txt).
#
# Known failures and re-runs: tests listed in e2e-known-failures.txt (the stable
# baseline failures, with their cause) run once, are reported, and are never re-run.
# Only tests that PASSED on the baseline (e2e-baseline-status.txt) and failed now are
# re-run, at most PARITY_E2E_RERUNS (default 2) times, through a filtered
# test-results/.last-run.json + --last-failed.
#
# * The suite is copied from <checkout>/e2e (override: PARITY_E2E_DIR) into
#   $PARITY_OUT/<label>/<prefix>-work, so the checkout stays clean. node_modules are
#   cached per package-lock hash in $PARITY_OUT/e2e-node_modules/.
# * PARITY_E2E_PROJECTS="a,b" narrows the Playwright projects.
#
# Outputs in $PARITY_OUT/<label>/ (prefix = e2e-replay | e2e-live | e2e):
#   <prefix>.json, <prefix>-rerun-N.json   Playwright JSON reports
#   <prefix>-summary.txt                   parity failures, regressions, pass-set check, ...
#   <prefix>-llm-stats.json, <prefix>-llm-misses.jsonl, <prefix>-embed-stats.json,
#   <prefix>-payloads.raw.jsonl, <prefix>-time.txt
# Exit code: 0 when there are no parity failures and no regressions, 1 otherwise.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$HERE/lib.sh"

LABEL="${1:?usage: e2e.sh <label> <checkout-dir>|--running [--tier replay|live|full] [playwright args]}"; shift
TARGET="${1:?checkout dir or --running}"; shift
TIER=replay
if [[ "${1:-}" == "--tier" ]]; then TIER="${2:?--tier needs a value}"; shift 2; fi
case "$TIER" in
  replay) PREFIX=e2e-replay; LLM=replay;  WORKERS="${PARITY_E2E_WORKERS:-4}"; (( WORKERS > 6 )) && WORKERS=6 ;;
  live)   PREFIX=e2e-live;   LLM=forward; WORKERS="${PARITY_E2E_WORKERS:-2}"; (( WORKERS > 2 )) && WORKERS=2 ;;
  full)   PREFIX=e2e;        LLM=forward; WORKERS="${PARITY_E2E_WORKERS:-2}"; (( WORKERS > 2 )) && WORKERS=2 ;;
  *) echo "unknown tier $TIER (replay|live|full)" >&2; exit 2 ;;
esac
LIVE_SPECS="${PARITY_E2E_LIVE_SPECS:-chat-guardrail-behavior rag-chat-quality guardrail-toggles beyond-work visitor-chat public-chat job-fit}"
OUT="$PARITY_OUT/$LABEL"; mkdir -p "$OUT"
RERUNS="${PARITY_E2E_RERUNS:-2}"
STARTED=0

collect() { # copy the proxy-side artifacts of this session next to the reports
  cp "$PARITY_STATE/embed-stats.json" "$OUT/$PREFIX-embed-stats.json" 2>/dev/null
  cp "$PARITY_STATE/llm-stats.json" "$OUT/$PREFIX-llm-stats.json" 2>/dev/null
  cp "$PARITY_STATE/payloads.raw.jsonl" "$OUT/$PREFIX-payloads.raw.jsonl" 2>/dev/null
  cp "$PARITY_STATE/llm-misses.jsonl" "$OUT/$PREFIX-llm-misses.jsonl" 2>/dev/null
}
cleanup() {
  if [[ $STARTED == 1 ]]; then
    "$HERE/stack.sh" down
    collect
    STARTED=0
  fi
}
trap cleanup EXIT

rm -f "$OUT/$PREFIX".json "$OUT/$PREFIX"-rerun-*.json* "$OUT/$PREFIX"-llm-*.json* "$OUT/$PREFIX-embed-stats.json" \
      "$OUT/$PREFIX-summary.txt"
if [[ "$TARGET" == "--running" ]]; then
  [[ -f "$PARITY_STATE/stack.env" ]] || { echo "no running stack" >&2; exit 3; }
  CO=$(grep '^PARITY_CHECKOUT=' "$PARITY_STATE/stack.env" | cut -d= -f2-)
else
  CO="$(cd "$TARGET" && pwd)"
  # RAGAS judging is 5 extra model calls per answer and no E2E test asserts on it; the
  # baseline was recorded without it, so replay and live keep it off too
  # (PARITY_FORWARD_RAGAS=1 turns it on: replay will then miss on the judge prompts).
  ENVF="$OUT/forward.env"; : >"$ENVF"
  [[ "${PARITY_FORWARD_RAGAS:-0}" == "1" ]] || echo "AI_AUDIT_RAGAS_ENABLED=false" >>"$ENVF"
  "$HERE/stack.sh" up "$CO" --llm "$LLM" --env-file "$ENVF" || exit 3
  STARTED=1
fi
grep -q "^PARITY_LLM_MODE=$LLM" "$PARITY_STATE/stack.env" || echo "WARNING: stack is not in $LLM mode" >&2

SRC_E2E="${PARITY_E2E_DIR:-$CO/e2e}"
WORK="$OUT/$PREFIX-work"
rm -rf "$WORK"; mkdir -p "$WORK"
( cd "$SRC_E2E" && tar --exclude=node_modules --exclude=test-results --exclude=playwright-report \
    --exclude='src/fixtures/.auth' -cf - . ) | ( cd "$WORK" && tar -xf - )
LOCKHASH=$(sha256sum "$WORK/package-lock.json" | cut -c1-16)
NM="$PARITY_OUT/e2e-node_modules/$LOCKHASH"
if [[ ! -d "$NM/node_modules" ]]; then
  echo "[e2e] npm ci (cache $NM)"
  mkdir -p "$NM"; cp "$WORK/package.json" "$WORK/package-lock.json" "$NM/"
  ( cd "$NM" && npm ci --no-audit --no-fund >/dev/null ) || { echo "npm ci failed" >&2; exit 4; }
fi
ln -s "$NM/node_modules" "$WORK/node_modules"
( cd "$WORK" && npx playwright install chromium >/dev/null 2>&1 ) || echo "[e2e] WARNING: playwright install chromium failed" >&2

PROJ_ARGS=()
if [[ -n "${PARITY_E2E_PROJECTS:-}" ]]; then
  IFS=',' read -ra P <<<"$PARITY_E2E_PROJECTS"; for p in "${P[@]}"; do PROJ_ARGS+=(--project "$p"); done
fi
FILTER=()
if [[ "$TIER" == "live" ]]; then read -ra FILTER <<<"$LIVE_SPECS"; fi

export BASE_URL="$PARITY_BASE/"
export TEST_ENV=local
export TEST_CLEANUP_API_KEY=test-cleanup-secret-key-dev
# The stack runs with INTERVIEWME_FEATURES_AI_PROMPTS_OVERRIDE_ENABLED=true (as DEV does);
# the specs that depend on that flag learn it from this variable.
export E2E_FEATURE_AI_PROMPTS_OVERRIDE=true
unset CI

run_pw() { # report-file extra-args...
  local report="$1"; shift
  ( cd "$WORK" && PLAYWRIGHT_JSON_OUTPUT_NAME="$report" \
      npx playwright test --workers="$WORKERS" --retries=0 --reporter=json,line "${PROJ_ARGS[@]}" "$@" ) \
      >"$report.log" 2>&1
}

SUMMARY=(python3 "$HERE/e2e_summary.py" "$OUT" --prefix "$PREFIX")
echo "[e2e] tier=$TIER run 1 against $BASE_URL (workers=$WORKERS) — log: $OUT/$PREFIX.json.log"
start=$(date +%s)
run_pw "$OUT/$PREFIX.json" "${FILTER[@]}" "$@"
t_first=$(( $(date +%s) - start ))
for i in $(seq 1 "$RERUNS"); do
  # only tests that passed on the baseline and are not known failures
  "${SUMMARY[@]}" --rerun-file "$WORK/test-results/.last-run.json" >"$OUT/$PREFIX-rerun-$i.list" || { rm -f "$OUT/$PREFIX-rerun-$i.list"; break; }
  echo "[e2e] re-run $i: $(grep -c '^rerun:' "$OUT/$PREFIX-rerun-$i.list") test(s) that passed on the baseline"
  run_pw "$OUT/$PREFIX-rerun-$i.json" --last-failed "${FILTER[@]}" "$@"
done
t_total=$(( $(date +%s) - start ))
if [[ $STARTED == 1 ]]; then
  cleanup   # stack down first, so the proxy counters and the miss log are complete
else        # --running: snapshot the counters of the stack that stays up
  python3 "$HERE/embed_report.py" "$(curl -fsS -m 5 "$(grep '^PARITY_PROXY=' "$PARITY_STATE/stack.env" | cut -d= -f2-)/__parity/stats")" \
    "$OUT/$PREFIX-embed-stats.json" "$OUT/$PREFIX-llm-stats.json" || true
  cp "$PARITY_STATE/llm-misses.jsonl" "$OUT/$PREFIX-llm-misses.jsonl" 2>/dev/null
fi
"${SUMMARY[@]}" --write >/dev/null; rc=$?
printf 'tier=%s workers=%s first_run_s=%s total_s=%s\n' "$TIER" "$WORKERS" "$t_first" "$t_total" | tee "$OUT/$PREFIX-time.txt"
head -n 60 "$OUT/$PREFIX-summary.txt"
exit $rc
