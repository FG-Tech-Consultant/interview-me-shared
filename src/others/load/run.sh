#!/usr/bin/env bash
# One load step: sampler + k6 → OUT_DIR/run-<vus>-<ts>.{json,csv,log}
#   bash run.sh <vus> [hold=4m] [ramp=2m]
# Env passthrough: THINK_MIN THINK_MAX MSGS_MIN MSGS_MAX SLUG BASE_URL OUT_DIR
set -u
VUS=${1:?vus}; HOLD=${2:-4m}; RAMP=${3:-2m}
HERE=$(cd "$(dirname "$0")" && pwd)
OUT=${OUT_DIR:-$HERE/out}; mkdir -p "$OUT"
TS=$(date -u +%Y%m%dT%H%M%SZ); TAG="run-${VUS}-${TS}"
K6_IMG=grafana/k6:2.3.0   # pinned (host rule: no floating tags)

bash "$HERE/sample.sh" "$OUT/$TAG.csv" 5 & SAMPLER=$!
echo "[$TAG] start vus=$VUS ramp=$RAMP hold=$HOLD" | tee "$OUT/$TAG.log"
sudo docker run --rm --network host -v "$HERE/k6:/scripts" -v "$OUT:/out" \
  -e VUS="$VUS" -e RAMP="$RAMP" -e HOLD="$HOLD" \
  -e THINK_MIN="${THINK_MIN:-20}" -e THINK_MAX="${THINK_MAX:-60}" \
  -e MSGS_MIN="${MSGS_MIN:-3}" -e MSGS_MAX="${MSGS_MAX:-8}" \
  -e SLUG="${SLUG:-fernando-gomes50}" -e BASE_URL="${BASE_URL:-http://127.0.0.1:8081}" \
  "$K6_IMG" run --quiet --summary-export "/out/$TAG.json" /scripts/profile-chat.js >> "$OUT/$TAG.log" 2>&1
RC=$?
kill "$SAMPLER" 2>/dev/null
echo "[$TAG] k6 exit=$RC" | tee -a "$OUT/$TAG.log"
grep -E 'chat_failed|chat_latency\.|chat_degraded|chat_5xx|chat_429|consent_failed|http_req_failed|iterations' "$OUT/$TAG.log" | head -12
# peak resource snapshot from the sampler
awk -F, 'NR>1 && $2!=""{print $2}' "$OUT/$TAG.csv" | sort -h | tail -1 | sed 's/^/  app_mem peak: /'
awk -F, 'NR>1{if($10+0>a)a=$10; if($11+0>p)p=$11; t=$12; if($9+0>th)th=$9; if($14+0>m)m=$14} END{printf "  hikari active peak=%s pending peak=%s timeouts=%s | threads peak=%s | mock inflight peak=%s\n",a,p,t,th,m}' "$OUT/$TAG.csv"
