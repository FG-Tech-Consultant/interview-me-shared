#!/usr/bin/env bash
# E2E gate: the Playwright suite against a local stack whose model calls go to the real
# claude-proxy (forward mode, at most 2 in flight).
#
#   e2e.sh <label> <checkout-dir> [playwright args...]   # stack up --llm forward, run, stack down
#   e2e.sh <label> --running [playwright args...]        # use the stack that is already up
#
# * The suite is copied from <checkout>/e2e (override: PARITY_E2E_DIR) into
#   $PARITY_OUT/<label>/e2e-work, so the checkout stays clean (auth state, reports and
#   test-results are written by Playwright next to the config). node_modules are cached
#   per package-lock hash in $PARITY_OUT/e2e-node_modules/.
# * BASE_URL=$PARITY_BASE/ ; workers: PARITY_E2E_WORKERS (default 2, max 2: the proxy
#   is shared with production).
# * Failed tests are re-run up to PARITY_E2E_RERUNS times (default 2) with
#   `--last-failed`, to separate flaky from stable failures.
# * By default every project of playwright.config.ts runs (PARITY_E2E_PROJECTS="a,b"
#   narrows it). Specs that cannot pass on a fresh local DB are NOT skipped: they show
#   up as stable failures and e2e_summary.py tags the known environmental ones (see
#   KNOWN_ENVIRONMENTAL there and the README).
#
# Outputs in $PARITY_OUT/<label>/:
#   e2e.json          Playwright JSON report of the first full run
#   e2e-rerun-N.json  reports of the re-runs
#   e2e-summary.txt   passed / flaky / failed / skipped titles + environmental notes
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$HERE/lib.sh"

LABEL="${1:?usage: e2e.sh <label> <checkout-dir>|--running [playwright args]}"; shift
TARGET="${1:?checkout dir or --running}"; shift
OUT="$PARITY_OUT/$LABEL"; mkdir -p "$OUT"
WORKERS="${PARITY_E2E_WORKERS:-2}"; (( WORKERS > 2 )) && WORKERS=2
RERUNS="${PARITY_E2E_RERUNS:-2}"
STARTED=0

cleanup() {
  if [[ $STARTED == 1 ]]; then
    "$HERE/stack.sh" down
    cp "$PARITY_STATE/embed-stats.json" "$OUT/e2e-embed-stats.json" 2>/dev/null
    cp "$PARITY_STATE/payloads.raw.jsonl" "$OUT/e2e-payloads.raw.jsonl" 2>/dev/null
  fi
}
trap cleanup EXIT

if [[ "$TARGET" == "--running" ]]; then
  [[ -f "$PARITY_STATE/stack.env" ]] || { echo "no running stack" >&2; exit 3; }
  CO=$(grep '^PARITY_CHECKOUT=' "$PARITY_STATE/stack.env" | cut -d= -f2-)
else
  CO="$(cd "$TARGET" && pwd)"
  # RAGAS judging is 5 extra model calls per answer and no E2E test asserts on it; keep
  # it off against the production-shared proxy unless asked (PARITY_FORWARD_RAGAS=1).
  ENVF="$OUT/forward.env"; : >"$ENVF"
  [[ "${PARITY_FORWARD_RAGAS:-0}" == "1" ]] || echo "AI_AUDIT_RAGAS_ENABLED=false" >>"$ENVF"
  "$HERE/stack.sh" up "$CO" --llm forward --env-file "$ENVF" || exit 3
  STARTED=1
fi
grep '^PARITY_LLM_MODE=forward' "$PARITY_STATE/stack.env" >/dev/null || echo "WARNING: stack is not in forward mode" >&2

SRC_E2E="${PARITY_E2E_DIR:-$CO/e2e}"
WORK="$OUT/e2e-work"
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

echo "[e2e] run 1 against $BASE_URL (workers=$WORKERS) — log: $OUT/e2e.json.log"
start=$(date +%s)
run_pw "$OUT/e2e.json" "$@"
for i in $(seq 1 "$RERUNS"); do
  python3 "$HERE/e2e_summary.py" "$OUT" --needs-rerun || break   # exit 0 = something to re-run
  echo "[e2e] re-run $i of the failed tests"
  run_pw "$OUT/e2e-rerun-$i.json" --last-failed "$@"
done
python3 "$HERE/e2e_summary.py" "$OUT" --write >/dev/null
echo "[e2e] done in $(( $(date +%s) - start ))s"
head -n 40 "$OUT/e2e-summary.txt"
