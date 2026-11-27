#!/usr/bin/env bash
# Sidecar sampler for a load run: every INTERVAL s, one CSV row with container
# memory/CPU, JVM heap/non-heap, threads, Hikari pool, and mock-llm inflight.
#   bash sample.sh out/run-50.csv [interval=5]
set -u
OUT=${1:?csv path}; INT=${2:-5}
APP=${APP:-interview-me-dev-app}; DB=${DB:-interview-me-dev-db}; OLLAMA=${OLLAMA:-interview-me-ollama}
ACT=${ACT:-http://127.0.0.1:8081/actuator/metrics}; MOCK=${MOCK:-http://127.0.0.1:3459/stats}

m() { curl -s --max-time 2 "$ACT/$1${2:+?tag=$2}" | grep -o '"value":[0-9.E-]*' | head -1 | cut -d: -f2; }
stat() { sudo docker stats --no-stream --format '{{.Name}} {{.MemUsage}} {{.CPUPerc}}' "$@" 2>/dev/null; }

echo "ts,app_mem,app_cpu,db_mem,db_cpu,ollama_cpu,heap_used,nonheap_used,threads_live,hikari_active,hikari_pending,hikari_timeout_total,http_active,mock_inflight,mock_peak,mock_total,mock_errs" > "$OUT"
while true; do
  S=$(stat "$APP" "$DB" "$OLLAMA")
  app=$(echo "$S" | awk -v n="$APP" '$1==n{print $2","$5}')
  db=$(echo "$S"  | awk -v n="$DB"  '$1==n{print $2","$5}')
  ol=$(echo "$S"  | awk -v n="$OLLAMA" '$1==n{print $5}')
  heap=$(m jvm.memory.used area:heap); nonheap=$(m jvm.memory.used area:nonheap)
  thr=$(m jvm.threads.live); hact=$(m hikaricp.connections.active); hpend=$(m hikaricp.connections.pending); htmo=$(m hikaricp.connections.timeout)
  hact_http=$(m tomcat.sessions.active.current)
  MK=$(curl -s --max-time 2 "$MOCK")
  mi=$(echo "$MK" | grep -o '"inflight":[0-9]*' | cut -d: -f2); mp=$(echo "$MK" | grep -o '"peakInflight":[0-9]*' | cut -d: -f2)
  mt=$(echo "$MK" | grep -o '"totalReqs":[0-9]*' | cut -d: -f2); me=$(echo "$MK" | grep -o '"totalErrs":[0-9]*' | cut -d: -f2)
  echo "$(date -u +%FT%TZ),${app:-,},${db:-,},${ol:-},${heap:-},${nonheap:-},${thr:-},${hact:-},${hpend:-},${htmo:-},${hact_http:-},${mi:-},${mp:-},${mt:-},${me:-}" >> "$OUT"
  sleep "$INT"
done
