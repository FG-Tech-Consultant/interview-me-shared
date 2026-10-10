#!/usr/bin/env bash
# Throwaway local stack for parity runs: pgvector DB + recording model proxy + the app
# built from ONE checkout + an nginx prefix gateway (same /interviewme-app/ subpath
# handling as the real edge, which strips the prefix before the app).
#
#   stack.sh up <checkout-dir> [--llm stub|forward|replay] [--no-build] [--env-file f]
#   stack.sh down
#   stack.sh status
#   stack.sh env            # prints the running stack's variables (sourceable)
#
# Topology (all loopback):
#   client -> 127.0.0.1:$PARITY_PORT/interviewme-app/*   nginx (prefix stripped)
#          -> 127.0.0.1:$PARITY_APP_PORT/*                 java -jar <checkout jar>
#   app    -> 127.0.0.1:$PARITY_PROXY_PORT/v1               record_proxy.py (stub|forward|replay)
#          -> 127.0.0.1:$PARITY_PROXY_PORT (ollama API)     record_proxy.py -> ollama (cached)
#   app    -> 127.0.0.1:$PARITY_DB_PORT                     $PARITY_DB_CONTAINER (tmpfs data)
#
# Only ONE stack may run on a host at a time: `up` takes $PARITY_LOCK_DIR/ai-parity-stack.lock
# through a holder process and `down` releases it. Wait for a busy lock with
# PARITY_STACK_LOCK_WAIT=<seconds> (default 0 = fail fast).
#
# App env mirrors the DEV compose (src/others/docker/compose.yaml): profile dev,
# provider openai via the proxy, model claude-sonnet-5, ollama embeddings, extra RAG
# LLM stages off, captcha off, notification e-mail off, routing on with provider
# openai only, failover on. Secrets (JWT / OAuth2 JWK / BYOK master keys) are random per
# `up`. Stub mode additionally raises two quotas so a long scripted flow is never cut by
# them (identical for every checkout, so parity is unaffected):
#   INTERVIEWME_RATE_LIMIT_CHAT_RPM=100000   (per-IP limiter; the scenario is one IP)
#   BILLING_FREE_CHAT_PER_MONTH=100000       (free tier; new tenants have 0 coins)
# Extra/overriding env: --env-file <file> with KEY=VALUE lines.
#
# --llm replay answers chat completions from the LLM cassette ($PARITY_LLM_CASSETTE);
# LLM_MISS=fail (default: miss -> HTTP 500 + llm-misses.jsonl) | record (miss -> claude-proxy,
# answer appended). The app env is the forward-mode env, so replay sends exactly the
# requests a forward run sends.
set -euo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib.sh
source "$HERE/lib.sh"

STACK_LOCK="$PARITY_LOCK_DIR/ai-parity-stack.lock"
GW_CONTAINER="${PARITY_GW_CONTAINER:-im-parity-gw}"
GW_IMAGE="${PARITY_GW_IMAGE:-nginx:1.29.8-alpine}"   # exact tag
mkdir -p "$PARITY_STATE"

log() { echo "[stack] $*" >&2; }
die() { log "ERROR: $*"; exit 1; }

alive() { [[ -f "$1" ]] && kill -0 "$(cat "$1")" 2>/dev/null; }

wait_http() { # url timeout_s expect_regex [pidfile that must stay alive]
  local url="$1" t="$2" re="${3:-}" pidf="${4:-}" end=$(( $(date +%s) + $2 ))
  while (( $(date +%s) < end )); do
    if [[ -n "$pidf" ]] && ! alive "$pidf"; then return 1; fi
    local body
    if body=$(curl -fsS -m 5 "$url" 2>/dev/null); then
      if [[ -z "$re" ]] || grep -qE "$re" <<<"$body"; then return 0; fi
    fi
    sleep 2
  done
  return 1
}

acquire_lock() {
  if alive "$PARITY_STATE/lock-holder.pid"; then die "this state dir already holds the stack lock (stack up twice?)"; fi
  rm -f "$PARITY_STATE/lock-holder.pid"
  local wait="${PARITY_STACK_LOCK_WAIT:-0}"
  # The holder keeps fd 9 (the flock) open for as long as it lives; `down` kills it.
  ( if flock -w "$wait" 9; then echo "$BASHPID" >"$PARITY_STATE/lock-holder.pid"; exec sleep infinity; else exit 1; fi ) \
    9>"$STACK_LOCK" </dev/null >/dev/null 2>&1 &
  local holder=$!
  for _ in $(seq 1 $(( wait * 10 + 30 ))); do
    [[ -f "$PARITY_STATE/lock-holder.pid" ]] && return 0
    kill -0 "$holder" 2>/dev/null || break
    sleep 0.1
  done
  die "another parity stack holds $STACK_LOCK (set PARITY_STACK_LOCK_WAIT=<s> to wait)"
}

release_lock() {
  if [[ -f "$PARITY_STATE/lock-holder.pid" ]]; then
    kill "$(cat "$PARITY_STATE/lock-holder.pid")" 2>/dev/null || true
    rm -f "$PARITY_STATE/lock-holder.pid"
  fi
}

checkout_fingerprint() { # HEAD sha + hash of uncommitted changes under src/
  local co="$1" head dirty
  head=$(git -C "$co" rev-parse HEAD)
  dirty=$(git -C "$co" status --porcelain -- src | sha256sum | cut -c1-12)
  echo "${head:0:12}-${dirty}"
}

build_jar() { # checkout -> path of a cached jar
  local co="$1" fp jar
  fp=$(checkout_fingerprint "$co")
  jar="$PARITY_OUT/jars/app-$fp.jar"
  mkdir -p "$PARITY_OUT/jars"
  if [[ -f "$jar" && "${PARITY_REBUILD:-0}" != "1" ]]; then
    log "reusing cached jar $jar"
    echo "$jar"; return 0
  fi
  log "building bootJar (with frontend) in $co/src — log: $PARITY_STATE/build.log"
  (
    cd "$co/src"
    rm -rf sboot/build/libs   # a stale jar must never be picked up
    flock "$PARITY_LOCK_DIR/gradle-${PARITY_GRADLE_LOCK:-base}.lock" \
      ./gradlew :sboot:bootJar -x test --no-daemon --max-workers=2 -Dorg.gradle.jvmargs=-Xmx1g
  ) >"$PARITY_STATE/build.log" 2>&1 || { tail -40 "$PARITY_STATE/build.log" >&2; die "bootJar build failed"; }
  local built
  built=$(find "$co/src/sboot/build/libs" -name 'sboot-*.jar' ! -name '*-plain.jar' | head -1)
  [[ -n "$built" ]] || die "no jar produced"
  unzip -l "$built" | grep -c 'BOOT-INF/classes/static/index.html' >/dev/null || die "jar has no frontend (static/index.html missing)"
  cp "$built" "$jar.tmp"
  inject_geo "$jar.tmp"
  mv "$jar.tmp" "$jar"
  echo "$jar"
}

# The GeoNames seed CSVs (db/data/geo/*.csv, loaded by a Liquibase changeset) are
# gitignored in this repo — they are generated by tooling/geonames-import.py (CC BY 4.0
# public data). Generate them once into $PARITY_GEO_DIR and add them to every jar the
# harness runs, so all checkouts boot on the same reference data.
# (Exactly what the tool writes, plus the header row Liquibase needs — see below.)
PARITY_GEO_DIR="${PARITY_GEO_DIR:-$PARITY_OUT/geo}"
inject_geo() {
  local jar="$1"
  if unzip -l "$jar" | grep -c 'BOOT-INF/classes/db/data/geo/countries.csv' >/dev/null; then return 0; fi
  if [[ ! -s "$PARITY_GEO_DIR/countries.csv" ]]; then
    log "generating GeoNames seed CSVs into $PARITY_GEO_DIR (tooling/geonames-import.py)"
    python3 "$HERE/../geonames-import.py" --out-dir "$PARITY_GEO_DIR" >&2 || die "geonames import failed"
  fi
  python3 - "$jar" "$PARITY_GEO_DIR" <<'PY' || die "could not add geo CSVs to $jar"
import sys, zipfile, os
jar, geo = sys.argv[1], sys.argv[2]
# Liquibase loadData maps columns by a header row; geonames-import.py writes none
# (the deployed CSVs carry one), so add it here when it is missing.
HEADERS = {"countries.csv": "iso2,iso3,name,continent,currency_code,phone_prefix",
           "admin1.csv": "country_iso2,code,name,ascii_name,geonames_id",
           "cities15000.csv": "geonames_id,country_iso2,admin1_code,name,ascii_name,population,latitude,longitude"}
with zipfile.ZipFile(jar, "a", compression=zipfile.ZIP_DEFLATED) as z:
    for f, header in HEADERS.items():
        data = open(os.path.join(geo, f), encoding="utf-8").read()
        if not data.startswith(header.split(",")[0] + ","):
            data = header + "\n" + data
        z.writestr("BOOT-INF/classes/db/data/geo/" + f, data.encode("utf-8"))
PY
  log "added GeoNames seed CSVs to $(basename "$jar")"
}

start_db() {
  local co="$1"
  pdocker rm -f "$PARITY_DB_CONTAINER" >/dev/null 2>&1 || true
  log "starting $PARITY_DB_CONTAINER ($PARITY_DB_IMAGE) on 127.0.0.1:$PARITY_DB_PORT"
  cp "$co/src/others/docker/postgresql/init-database.sh" "$PARITY_STATE/init-database.sh"
  chmod 0755 "$PARITY_STATE/init-database.sh"
  pdocker run -d --name "$PARITY_DB_CONTAINER" \
    -e POSTGRES_USER=postgres -e POSTGRES_PASSWORD="$DB_PASSWORD" -e POSTGRES_DB=interview_me \
    -p "127.0.0.1:${PARITY_DB_PORT}:5432" \
    --tmpfs /var/lib/postgresql:rw,size=2g \
    -v "$PARITY_STATE/init-database.sh:/docker-entrypoint-initdb.d/init-database.sh:ro" \
    --label ai-parity=1 \
    "$PARITY_DB_IMAGE" >/dev/null
  for _ in $(seq 1 60); do
    if PGPASSWORD="$DB_PASSWORD" psql -h 127.0.0.1 -p "$PARITY_DB_PORT" -U postgres -d interview_me -tAc \
        "select 1 from pg_extension where extname='vector'" 2>/dev/null | grep -q 1; then
      return 0
    fi
    sleep 1
  done
  die "database did not become ready"
}

start_proxy() {
  local mode="$1"
  : >"$PARITY_STATE/payloads.raw.jsonl"
  rm -f "$PARITY_STATE/embed-stats.json" "$PARITY_STATE/llm-stats.json" "$PARITY_STATE/llm-misses.jsonl"
  log "embeddings: EMBED_MODE=$EMBED_MODE cassette=$PARITY_CASSETTE"
  [[ "$mode" == "replay" ]] && log "llm: replay from $PARITY_LLM_CASSETTE (LLM_MISS=$LLM_MISS)"
  nohup python3 "$HERE/record_proxy.py" --mode "$mode" --port "$PARITY_PROXY_PORT" \
    --log "$PARITY_STATE/payloads.raw.jsonl" --cassette "$PARITY_CASSETTE" --embed-mode "$EMBED_MODE" \
    --llm-cassette "$PARITY_LLM_CASSETTE" --llm-miss "$LLM_MISS" --llm-miss-log "$PARITY_STATE/llm-misses.jsonl" \
    --upstream "$PARITY_UPSTREAM_LLM" --ollama "$PARITY_UPSTREAM_OLLAMA" --max-concurrent 2 \
    >"$PARITY_STATE/proxy.log" 2>&1 &
  echo $! >"$PARITY_STATE/proxy.pid"
  wait_http "http://127.0.0.1:$PARITY_PROXY_PORT/__parity/stats" 20 '"mode"' || die "proxy did not start (see $PARITY_STATE/proxy.log)"
}

start_gateway() {
  cat >"$PARITY_STATE/nginx.conf" <<NGX
server {
    listen 127.0.0.1:${PARITY_PORT};
    client_max_body_size 20m;
    location = /interviewme-app { return 301 /interviewme-app/; }
    location /interviewme-app/ {
        proxy_pass http://127.0.0.1:${PARITY_APP_PORT}/;
        proxy_http_version 1.1;
        proxy_set_header Host \$http_host;
        proxy_set_header X-Real-IP \$remote_addr;
        proxy_set_header X-Forwarded-For \$proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto \$scheme;
        proxy_set_header Connection "";
        proxy_buffering off;
        proxy_cache off;
        proxy_read_timeout 900s;
        proxy_send_timeout 900s;
    }
}
NGX
  chmod 0644 "$PARITY_STATE/nginx.conf"
  pdocker rm -f "$GW_CONTAINER" >/dev/null 2>&1 || true
  pdocker run -d --name "$GW_CONTAINER" --network host --label ai-parity=1 \
    -v "$PARITY_STATE/nginx.conf:/etc/nginx/conf.d/default.conf:ro" "$GW_IMAGE" >/dev/null
}

app_env() { # mode
  local mode="$1"
  cat <<ENV
SPRING_PROFILES_ACTIVE=dev
JAVA_TOOL_OPTIONS=-Xms256m -Xmx1024m
SERVER_PORT=$PARITY_APP_PORT
SERVER_ADDRESS=127.0.0.1
SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:$PARITY_DB_PORT/interview_me
SPRING_DATASOURCE_USERNAME=postgres
SPRING_DATASOURCE_PASSWORD=$DB_PASSWORD
DATABASE_PASSWORD=$DB_PASSWORD
JWT_SECRET=$(openssl rand -base64 48 | tr -d '\n')
JWT_EXPIRATION_MS=86400000
AI_DEFAULT_PROVIDER=openai
OPENAI_API_KEY=not-needed
OPENAI_BASE_URL=http://127.0.0.1:$PARITY_PROXY_PORT/v1
OPENAI_CHAT_MODEL=claude-sonnet-5
GEMINI_API_KEY=
CLAUDE_API_KEY=
OLLAMA_BASE_URL=http://127.0.0.1:$PARITY_PROXY_PORT
OLLAMA_CHAT_MODEL=qwen2.5:7b
AI_EMBEDDING_PROVIDER=ollama
AI_RAG_HYDE_ENABLED=false
AI_RAG_MULTI_QUERY_ENABLED=false
AI_RAG_COMPRESSION_ENABLED=false
AI_RAG_RERANK_ENABLED=false
AI_RAG_RERANK_PROVIDER=openai
TEST_CLEANUP_API_KEY=test-cleanup-secret-key-dev
MAIL_USERNAME=
MAIL_PASSWORD=
NOTIFICATION_EMAIL_ENABLED=false
NOTIFICATION_BASE_URL=http://127.0.0.1:$PARITY_PORT/interviewme-app
AI_ROUTING_ENABLED=true
AI_ROUTING_PROVIDERS=openai
AI_LB_ENABLED=false
AI_LB_WEIGHTS=
AI_FAILOVER_ENABLED=true
CODEX_BASE_URL=http://127.0.0.1:$PARITY_PROXY_PORT/codex/v1
CODEX_CHAT_MODEL=gpt-5.1-codex-mini
AI_CLIENT_CONNECT_TIMEOUT_MS=5000
AI_CLIENT_READ_TIMEOUT_MS=120000
ALERT_ADMIN_EMAIL=
BILLING_UNLIMITED_TENANTS=
INTERVIEWME_OAUTH2_ISSUER=$PARITY_BASE
OAUTH2_JWK_MASTER_KEY_B64=$(openssl rand -base64 32 | tr -d '\n')
LLM_BYOK_MASTER_KEY_B64=$(openssl rand -base64 32 | tr -d '\n')
GOOGLE_OAUTH_CLIENT_ID=placeholder-client-id
GOOGLE_OAUTH_CLIENT_SECRET=placeholder-client-secret
LADYBUGDB_PATH=$PARITY_STATE/data/graph.lbug
INTERVIEWME_SECURITY_CAPTCHA_ENABLED=false
INTERVIEWME_FEATURES_AI_PROMPTS_OVERRIDE_ENABLED=true
INTERVIEWME_LLM_MAX_CONCURRENT=2
MANAGEMENT_HEALTH_MAIL_ENABLED=false
ENV
  if [[ "$mode" == "stub" ]]; then
    echo "INTERVIEWME_RATE_LIMIT_CHAT_RPM=100000"
    echo "BILLING_FREE_CHAT_PER_MONTH=100000"
  fi
}

start_app() { # jar mode env_file
  local jar="$1" mode="$2" extra="${3:-}"
  mkdir -p "$PARITY_STATE/data" "$PARITY_STATE/app-cwd"
  app_env "$mode" >"$PARITY_STATE/app.env"
  if [[ -n "$extra" ]]; then grep -E '^[A-Za-z_][A-Za-z0-9_]*=' "$extra" >>"$PARITY_STATE/app.env" || true; fi
  chmod 0600 "$PARITY_STATE/app.env"
  : >"$PARITY_STATE/migration-repairs.txt"
  local attempt
  for attempt in $(seq 1 "${PARITY_MIGRATION_REPAIRS:-25}"); do
    log "starting app $jar on 127.0.0.1:$PARITY_APP_PORT (log: $PARITY_STATE/app.log)"
    (
      cd "$PARITY_STATE/app-cwd"
      while IFS= read -r line; do [[ "$line" == *=* ]] && export "${line%%=*}=${line#*=}"; done <"$PARITY_STATE/app.env"
      exec java -XX:+UseContainerSupport -Djava.security.egd=file:/dev/./urandom -jar "$jar"
    ) >"$PARITY_STATE/app.log" 2>&1 </dev/null &
    echo $! >"$PARITY_STATE/app.pid"
    if wait_http "$PARITY_BASE/actuator/health" "${PARITY_BOOT_TIMEOUT:-300}" '"status":"UP"' "$PARITY_STATE/app.pid"; then
      return 0
    fi
    repair_migration || break
  done
  tail -60 "$PARITY_STATE/app.log" >&2
  curl -sS -m 5 "$PARITY_BASE/actuator/health" >&2 || true
  die "app did not report UP at $PARITY_BASE/actuator/health"
}

# Fresh-database repair. The changelog of this repo cannot be applied to an EMPTY
# database: some changesets create an object an earlier changeset already created
# (e.g. oauth2_audit_log is created by both 20260503090715-5 and 20260506160610-1).
# The long-lived DEV/PROD databases never replay them, so the defect is invisible
# there. When boot fails on such an "already exists" error, the harness records that
# changeset as MARK_RAN (exactly what a <preConditions onFail="MARK_RAN"> would do) and
# boots again. Every repair is listed in $PARITY_STATE/migration-repairs.txt, so a
# checkout that needs a different set of repairs is visible.
repair_migration() {
  local line file id author
  line=$(grep -m1 -oE 'Migration failed for changeset [^ ]+::[^ ]+::[^ :]+' "$PARITY_STATE/app.log" || true)
  [[ -n "$line" ]] || return 1
  grep -qE 'already exists' "$PARITY_STATE/app.log" || return 1
  line=${line#Migration failed for changeset }
  file=${line%%::*}; line=${line#*::}; id=${line%%::*}; author=${line#*::}
  log "fresh-db repair: MARK_RAN $file::$id::$author (object already exists)"
  echo "$file::$id::$author" >>"$PARITY_STATE/migration-repairs.txt"
  pkill -P "$(cat "$PARITY_STATE/app.pid")" 2>/dev/null || true
  kill "$(cat "$PARITY_STATE/app.pid")" 2>/dev/null || true
  PGPASSWORD="$DB_PASSWORD" psql -h 127.0.0.1 -p "$PARITY_DB_PORT" -U postgres -d interview_me -v ON_ERROR_STOP=1 -qX <<SQL >&2
INSERT INTO databasechangelog (id, author, filename, dateexecuted, orderexecuted, exectype, md5sum, description, comments, liquibase)
SELECT '$id', '$author', '$file', now(), coalesce(max(orderexecuted), 0) + 1, 'MARK_RAN', NULL,
       'ai-parity fresh-db repair', 'object already existed', '4.25.1' FROM databasechangelog;
DELETE FROM databasechangeloglock;
SQL
}

cmd_up() {
  local co="" mode="stub" build=1 envfile=""
  while [[ $# -gt 0 ]]; do
    case "$1" in
      --llm) mode="$2"; shift 2 ;;
      --no-build) build=0; shift ;;
      --env-file) envfile="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")"; shift 2 ;;
      -*) die "unknown option $1" ;;
      *) co="$1"; shift ;;
    esac
  done
  [[ -n "$co" ]] || die "usage: stack.sh up <checkout-dir> [--llm stub|forward|replay]"
  [[ "$mode" == "stub" || "$mode" == "forward" || "$mode" == "replay" ]] || die "--llm must be stub, forward or replay"
  co="$(cd "$co" && pwd)"
  [[ -d "$co/src/sboot" ]] || die "$co does not look like an Interview Me checkout"
  acquire_lock
  UP_OK=0
  trap 'if [[ $UP_OK != 1 ]]; then log "up failed — tearing down"; cmd_down >/dev/null 2>&1 || true; fi' EXIT
  DB_PASSWORD="parity-$(openssl rand -hex 8)"
  local jar
  if [[ $build == 1 ]]; then jar=$(build_jar "$co"); else
    jar="$PARITY_OUT/jars/app-$(checkout_fingerprint "$co").jar"; [[ -f "$jar" ]] || die "no cached jar for $co (drop --no-build)"
  fi
  rm -rf "$PARITY_STATE/data" "$PARITY_STATE/app-cwd"
  start_db "$co"
  start_proxy "$mode"
  start_gateway
  start_app "$jar" "$mode" "$envfile"
  cat >"$PARITY_STATE/stack.env" <<EOF
PARITY_CHECKOUT=$co
PARITY_CHECKOUT_REV=$(git -C "$co" rev-parse HEAD)
PARITY_CHECKOUT_FP=$(checkout_fingerprint "$co")
PARITY_JAR=$jar
PARITY_LLM_MODE=$mode
PARITY_BASE=$PARITY_BASE
PARITY_PROXY=http://127.0.0.1:$PARITY_PROXY_PORT
PARITY_RAW_PAYLOADS=$PARITY_STATE/payloads.raw.jsonl
PARITY_DB_URL=postgresql://postgres:$DB_PASSWORD@127.0.0.1:$PARITY_DB_PORT/interview_me
PARITY_APP_LOG=$PARITY_STATE/app.log
EOF
  UP_OK=1
  log "UP: $PARITY_BASE  (llm=$mode, checkout=$co @ $(git -C "$co" rev-parse --short HEAD))"
}

# Embedding cassette counters of the session that is ending: written to
# $PARITY_STATE/embed-stats.json and printed, so every run shows whether ollama was called.
embed_report() {
  local stats
  stats=$(curl -fsS -m 5 "http://127.0.0.1:$PARITY_PROXY_PORT/__parity/stats" 2>/dev/null) || return 0
  python3 "$HERE/embed_report.py" "$stats" "$PARITY_STATE/embed-stats.json" "$PARITY_STATE/llm-stats.json" >&2 || true
}

cmd_down() {
  if alive "$PARITY_STATE/proxy.pid"; then embed_report; fi
  if alive "$PARITY_STATE/app.pid"; then
    local pid; pid=$(cat "$PARITY_STATE/app.pid")
    kill "$pid" 2>/dev/null || true
    for _ in $(seq 1 30); do kill -0 "$pid" 2>/dev/null || break; sleep 1; done
    kill -9 "$pid" 2>/dev/null || true
  fi
  if alive "$PARITY_STATE/proxy.pid"; then kill "$(cat "$PARITY_STATE/proxy.pid")" 2>/dev/null || true; fi
  pdocker rm -f "$GW_CONTAINER" >/dev/null 2>&1 || true
  pdocker rm -f "$PARITY_DB_CONTAINER" >/dev/null 2>&1 || true
  rm -rf "$PARITY_STATE/data" "$PARITY_STATE/app-cwd" "$PARITY_STATE/app.env" "$PARITY_STATE/init-database.sh"
  rm -f "$PARITY_STATE/app.pid" "$PARITY_STATE/proxy.pid" "$PARITY_STATE/stack.env"
  release_lock
  log "DOWN"
}

cmd_status() {
  local s=0
  if [[ -f "$PARITY_STATE/stack.env" ]]; then cat "$PARITY_STATE/stack.env" | grep -v PARITY_DB_URL; else echo "no stack.env"; fi
  alive "$PARITY_STATE/lock-holder.pid" && echo "lock: held" || echo "lock: free (by this state dir)"
  alive "$PARITY_STATE/app.pid" && echo "app: running pid $(cat "$PARITY_STATE/app.pid")" || { echo "app: stopped"; s=1; }
  alive "$PARITY_STATE/proxy.pid" && echo "proxy: $(curl -fsS -m 3 "http://127.0.0.1:$PARITY_PROXY_PORT/__parity/stats" 2>/dev/null)" || { echo "proxy: stopped"; s=1; }
  pdocker ps --filter "name=^${PARITY_DB_CONTAINER}$" --filter "name=^${GW_CONTAINER}$" --format '{{.Names}}: {{.Status}}'
  echo "health: $(curl -sS -m 5 "$PARITY_BASE/actuator/health" 2>/dev/null | head -c 300)"
  return $s
}

case "${1:-}" in
  up) shift; cmd_up "$@" ;;
  down) cmd_down ;;
  status) cmd_status ;;
  env) cat "$PARITY_STATE/stack.env" ;;
  *) echo "usage: stack.sh up <checkout> [--llm stub|forward|replay] [--no-build] [--env-file f] | down | status | env" >&2; exit 2 ;;
esac
