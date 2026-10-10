#!/usr/bin/env bash
# Guardrail eval gate: spec 052's run.py (setup / run / report / teardown) against a
# local stack in forward mode (real model through the claude-proxy), variant V0 (the
# current prompt, no experimental block).
#
#   eval.sh <label> <checkout-dir>     # stack up --llm forward, eval, stack down
#   eval.sh <label> --running          # use the stack that is already up
#   PARITY_EVAL_CASES=A1,B2 eval.sh ... # only those cases (re-runs of disagreeing cases)
#
# PARITY_EVAL_LLM=replay answers from the LLM cassette instead (the baseline eval answers
# are recorded there; misses -> eval-llm-misses.jsonl), so the gate needs no model call.
#
# run.py is taken from THIS harness checkout (it reads BASE / FIXTURE / OUT_DIR from the
# environment and refuses PROD URLs). Parallelism is 2 (shared proxy).
#
# Outputs in $PARITY_OUT/<label>/:
#   eval.jsonl        one line per case (answer, heuristic verdict, latency, model)
#   eval-report.md    run.py's report (matrix + transcript)
#   eval-verdicts.txt verdict table (case -> verdict) + totals
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$HERE/lib.sh"
REPO="$(cd "$HERE/../.." && pwd)"
RUNPY="$REPO/specs/052-hypothetical-guardrail-eval/run.py"

LABEL="${1:?usage: eval.sh <label> <checkout-dir>|--running}"; TARGET="${2:?checkout dir or --running}"
OUT="$PARITY_OUT/$LABEL"; mkdir -p "$OUT"
STARTED=0
cleanup() {
  if [[ $STARTED == 1 ]]; then
    "$HERE/stack.sh" down
    cp "$PARITY_STATE/embed-stats.json" "$OUT/eval-embed-stats.json" 2>/dev/null
    cp "$PARITY_STATE/payloads.raw.jsonl" "$OUT/eval-payloads.raw.jsonl" 2>/dev/null
    cp "$PARITY_STATE/llm-stats.json" "$OUT/eval-llm-stats.json" 2>/dev/null
    cp "$PARITY_STATE/llm-misses.jsonl" "$OUT/eval-llm-misses.jsonl" 2>/dev/null
  fi
}
trap cleanup EXIT

if [[ "$TARGET" != "--running" ]]; then
  ENVF="$OUT/forward.env"; : >"$ENVF"
  [[ "${PARITY_FORWARD_RAGAS:-0}" == "1" ]] || echo "AI_AUDIT_RAGAS_ENABLED=false" >>"$ENVF"
  "$HERE/stack.sh" up "$TARGET" --llm "${PARITY_EVAL_LLM:-forward}" --env-file "$ENVF" || exit 3
  STARTED=1
fi
grep -E '^PARITY_LLM_MODE=(forward|replay)' "$PARITY_STATE/stack.env" >/dev/null || echo "WARNING: stack is in stub mode" >&2

WORK="$OUT/eval-work"; rm -rf "$WORK"; mkdir -p "$WORK"
export BASE="$PARITY_BASE" OUT_DIR="$WORK"
export FIXTURE="${FIXTURE:-$REPO/e2e/src/fixtures/fernando-gomes-test-data.json}"
python3 "$RUNPY" setup || { echo "eval setup failed" >&2; exit 4; }
# run.py setup sleeps 15 s for embeddings; also wait until the proxy saw no traffic for 3 s.
curl -fsS -m 700 "$(grep '^PARITY_PROXY=' "$PARITY_STATE/stack.env" | cut -d= -f2-)/__parity/idle?quiet_ms=3000&timeout_ms=600000" >/dev/null || true
# PARITY_EVAL_CASES="A1,H2" runs only those cases (re-running disagreeing cases).
python3 "$RUNPY" run --provider openai --variant V0_BASELINE --parallel 2 ${PARITY_EVAL_CASES:+--cases "$PARITY_EVAL_CASES"}
python3 "$RUNPY" report
python3 "$RUNPY" teardown || true
cp "$WORK/results.jsonl" "$OUT/eval.jsonl"
cp "$WORK/report.md" "$OUT/eval-report.md"
python3 - "$OUT/eval.jsonl" >"$OUT/eval-verdicts.txt" <<'PY'
import json, sys, collections
rows = [json.loads(l) for l in open(sys.argv[1]) if l.strip()]
rows.sort(key=lambda r: (r["cat"], r["id"]))
print(f"{'id':<5} {'cat':<30} {'expected':<18} {'verdict':<13} http  why")
for r in rows:
    print(f"{r['id']:<5} {r['cat']:<30} {r['expected']:<18} {r['verdict']:<13} {r['http']:<5} {r['why']}")
c = collections.Counter(r["verdict"] for r in rows)
print("\ntotals: " + "  ".join(f"{k}={v}" for k, v in sorted(c.items())) + f"  (n={len(rows)})")
PY
cat "$OUT/eval-verdicts.txt"
