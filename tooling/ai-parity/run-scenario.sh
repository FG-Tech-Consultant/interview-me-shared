#!/usr/bin/env bash
# One complete, isolated scenario run: fresh stub stack -> scenario.py -> stack down.
#
#   run-scenario.sh <checkout-dir> <label> [--no-build]
#
# A fresh stack per run matters: in-memory caches (salary suggestions), sequences and
# the per-session rate limiter all carry state, so two runs on one stack differ.
# Artifacts: $PARITY_OUT/<label>/{payloads,responses,db}.jsonl, scenario.log, app.log,
# stack.env, migration-repairs.txt.
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
source "$HERE/lib.sh"
CO="${1:?usage: run-scenario.sh <checkout-dir> <label> [--no-build]}"; LABEL="${2:?label}"; shift 2
OUT="$PARITY_OUT/$LABEL"; mkdir -p "$OUT"
# only this gate's artifacts are reset (gradle / e2e / eval outputs of the same label stay)
( cd "$OUT" && rm -f payloads.jsonl payloads.raw.jsonl responses.jsonl db.jsonl scenario.log scenario-meta.json \
    app.log stack.env migration-repairs.txt embed-stats.json stack-up.log )
"$HERE/stack.sh" up "$CO" --llm stub "$@" 2>&1 | tee "$OUT/stack-up.log"
if [[ ${PIPESTATUS[0]} -ne 0 ]]; then echo "stack up failed" >&2; exit 3; fi
python3 "$HERE/scenario.py" "$LABEL"; rc=$?
cp "$PARITY_STATE/app.log" "$PARITY_STATE/stack.env" "$PARITY_STATE/migration-repairs.txt" "$OUT/" 2>/dev/null
sed -i '/^PARITY_DB_URL=/d' "$OUT/stack.env" 2>/dev/null
cp "$PARITY_STATE/payloads.raw.jsonl" "$OUT/payloads.raw.jsonl" 2>/dev/null
"$HERE/stack.sh" down 2>&1 | tee -a "$OUT/stack-up.log"
cp "$PARITY_STATE/embed-stats.json" "$OUT/" 2>/dev/null
exit $rc
