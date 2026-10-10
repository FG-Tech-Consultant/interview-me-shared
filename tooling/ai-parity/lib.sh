# Shared defaults for the ai-parity harness. Every value can be overridden from the
# environment; nothing here is a secret.
PARITY_OUT="${PARITY_OUT:-/tmp/claude-$(id -u)/ai-parity}"
PARITY_LOCK_DIR="${PARITY_LOCK_DIR:-/tmp/claude-$(id -u)}"
PARITY_STATE="${PARITY_STATE:-$PARITY_OUT/.stack}"          # pid files, temp data, logs of the running stack
PARITY_DB_IMAGE="${PARITY_DB_IMAGE:-pgvector/pgvector:0.8.6-pg18-bookworm}"   # exact tag, never floating
PARITY_DB_CONTAINER="${PARITY_DB_CONTAINER:-im-parity-db}"
PARITY_DB_PORT="${PARITY_DB_PORT:-55432}"
PARITY_APP_PORT="${PARITY_APP_PORT:-18180}"     # Spring Boot (context path /), loopback only
PARITY_PORT="${PARITY_PORT:-18181}"             # prefix gateway: /interviewme-app/* -> app (like nginx)
PARITY_PROXY_PORT="${PARITY_PROXY_PORT:-13457}" # recording LLM/embedding proxy
PARITY_UPSTREAM_LLM="${PARITY_UPSTREAM_LLM:-http://127.0.0.1:3457/v1}"
PARITY_UPSTREAM_OLLAMA="${PARITY_UPSTREAM_OLLAMA:-http://127.0.0.1:11434}"
# Embedding cassette (committed): fixed vectors for fixed texts, so runs do not call ollama.
# EMBED_MODE: cache (default; miss -> ollama + append) | strict (miss -> HTTP 500) | live.
PARITY_CASSETTE="${PARITY_CASSETTE:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/cassettes/embeddings.jsonl}"
EMBED_MODE="${EMBED_MODE:-cache}"
# LLM cassette (committed): recorded baseline answers for `--llm replay`.
# LLM_MISS: fail (default; miss -> HTTP 500 + llm-misses.jsonl) | record (miss -> claude-proxy + append).
PARITY_LLM_CASSETTE="${PARITY_LLM_CASSETTE:-$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/cassettes/llm.jsonl}"
LLM_MISS="${LLM_MISS:-fail}"
PARITY_BASE="${PARITY_BASE:-http://127.0.0.1:${PARITY_PORT}/interviewme-app}"
mkdir -p "$PARITY_OUT" "$PARITY_LOCK_DIR"

# docker CLI. On the reference host the user is not in the docker group, so docker is
# reached through `sudo -n -u <self> -g docker` (process stays owned by the user).
# Set PARITY_DOCKER_WRAP=0 where plain `docker` works.
pdocker() {
  if [[ "${PARITY_DOCKER_WRAP:-1}" == "1" ]]; then
    sudo -n -u "$(id -un)" -g docker docker "$@"
  else
    docker "$@"
  fi
}
