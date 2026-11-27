# Load study — public profile chat (DEV only)

Goal: find the **app-side** ceiling (memory, DB pool, threads, RAG/embeddings) for
simultaneous visitor sessions, *independently* of the CLI-backed LLM proxies, which
hang at ~6 concurrent calls and cost Max-plan quota. Phase A swaps the LLM for a mock;
Phase B (small doses, real proxies) calibrates the gate. Never against PROD.

## Layout

| File | Role |
|---|---|
| `mock-llm/server.js` | OpenAI-compatible `/v1/chat/completions` with 6–12 s latency, unbounded concurrency, `GET /stats`. No deps. |
| `k6/profile-chat.js` | One VU = one visitor: consent gate → 3–8 messages on one session, 20–60 s think time. |
| `k6/questions.json` | Question pool by category/weight, modelled on the 2026-09-25 talk (rewritten, no visitor text). |
| `sample.sh` | 5 s sidecar: container mem/CPU, JVM heap/non-heap, threads, Hikari active/pending/timeouts, mock in-flight → CSV. |
| `run.sh` | One step: sampler + k6 → `out/run-<vus>-<ts>.{json,csv,log}` + peak summary. |

## Phase A — mock LLM (zero quota)

```bash
# 1. UFW: the DEV bridge must reach the mock on the host (same pattern as 3457/3458)
sudo ufw insert 3 allow from 172.19.0.0/16 to any port 3459 proto tcp comment 'mock-llm load test'

# 2. mock on the host
cd src/others/load/mock-llm && nohup node server.js > /tmp/mock.log 2>&1 &
curl -s 127.0.0.1:3459/stats

# 3. DEV → mock, limits open (others/docker/.env; all gitignored)
IM_OPENAI_BASE_URL=http://host.docker.internal:3459/v1
IM_LLM_MAX_CONCURRENT=500
IM_RATE_LIMIT_CHAT_RPM=100000          # k6 comes from one IP
IM_JAVA_TOOL_OPTIONS=-Xms1024m -Xmx3072m -XX:NativeMemoryTracking=summary
cd src/others/docker && sudo docker compose up -d interview-me-app
curl -s 127.0.0.1:8081/actuator/health | grep -o '"baseUrl":"[^"]*"'   # must show :3459

# 4. one step, or a ladder
cd src/others/load
bash run.sh 50            # vus [hold=4m] [ramp=2m]
for v in 50 150 300 500; do bash run.sh $v 4m 2m; done
```

Compose defaults now mirror PROD (`mem_limit` 4 GB, `-Xmx3072m`, `DB_POOL_MAX` 60) and are
overridable per run via `IM_APP_MEM_LIMIT`, `IM_JAVA_TOOL_OPTIONS`, `IM_DB_POOL_MAX`.

**Back to the real proxy:** remove the four `IM_*` lines above from `.env`, `up -d` again,
`pkill -f '^node server.js'`. The UFW rule can stay (bridge-only) or `ufw delete` it.

Tenant 620 (`fernando-gomes50`) is in `IM_BILLING_UNLIMITED_TENANTS`, so the free-tier row
lock (which serialises turns per tenant) is out of the picture — same as PROD tenant 1.

## Phase B — real proxies, small doses

Same script, `IM_OPENAI_BASE_URL` back to `:3457`, `IM_LLM_MAX_CONCURRENT` at the candidate
value, `THINK_MIN/MAX` short, and **VUS ≤ 30** — ~150 requests total is the budget agreed.
Watch `~/security-evidence/proxy-watch.sh '15 minutes ago'` for peak in-flight and errors.

## Results

See `RESULTS.md` (filled per run; raw `out/` stays local).
