# Load study results — 2026-09-28 (DEV, mock LLM)

Host: Contabo app VPS, 8 vCPU / 23 GB, shared with PROD (idle at the time, 00:30–01:50 CEST).
DEV app container 4 GB / `-Xmx3072m` (mirrors PROD). LLM = `mock-llm` (6–12 s latency,
unbounded). Visitor model: consent → 3–8 messages/session, 20–60 s think time unless noted.
`k6 exit=99` only means an informational threshold (p95 < 20 s / fail < 2%) was crossed.

## Timeline

| # | Build | Pool | Sessions | Think | Msgs | Failed | p50 / p99 | App RSS peak | What broke |
|---|---|---|---|---|---|---|---|---|---|
| 1 | 1.92.0 | 60 | 50 | 20–60 s | 411 | **9 %** | 8.6 s / 12.1 s | **4 GB → OOM-kill** | LadybugDB native leak (see below) |
| 2 | 1.92.0 | 60 | 150 | 20–60 s | — | — | — | OOM-kill again at ~2 min | same |
| 3 | 1.92.0 | 60 | 50 | 5–10 s | — | — | — | OOM-kill in ~4 min | same, reproduced 3× |
| 4 | **1.92.1** | 60 | 50 | 5–10 s | 1373 | 0 % | 9.3 s / 12.2 s | **1.29 GB, flat** | nothing |
| 5 | 1.92.1 | 60 | 150 | 20–60 s | 1223 | 0 % | 9.2 s / 12.7 s | 1.29 GB | nothing (hikari peak 36) |
| 6 | 1.92.1 | 60 | 300 | 20–60 s | 1477 | **44 %** | 30 s / 68 s | 1.35 GB | **Hikari pool**: 60 active, 253 waiting, 1220 timeouts |
| 7 | 1.92.1 | 60 | 500 | 20–60 s | 2162 | **68 %** | 30 s / 70 s | 1.40 GB | Hikari pool: 387 waiting, 3908 timeouts |
| 8 | 1.92.2 | **200** | 300 | 20–60 s | 2404 | 0 % | 9.4 s / 12.9 s | 1.33 GB | nothing (hikari peak 74) |
| 9 | 1.92.2 | 200 | 500 | 20–60 s | 3750 | 0 % | 12.5 s / 24.2 s | 1.63 GB | **CPU**: Ollama embeddings at 650–700 % (7 of 8 cores), app 80 %; hikari peak 180 |

Baseline app overhead on top of the mock: ~0.3 s per turn (runs 4–8).

## Findings, in the order they bite

### 1. LadybugDB native memory leak — the PROD OOM of 2026-09-25 (fixed in 1.92.1)

Not the Java heap. `QueryResult`/`FlatTuple`/`Value` from the embedded graph DB (LadybugDB,
Kùzu fork) are native handles and were never closed; Graph RAG opens ~40 per turn → ~7 MB
per message, invisible to `jvm.memory.*` and to NMT (JVM `reserved=4.8 GB` while RSS was
3+ GB). Signature: one anonymous 8 TB mapping (`total-vm 8.6 TB` in dmesg) whose RSS grows
~0.4 GB/min. Its buffer pool default is ~80 % of **host** RAM, not the cgroup.
Found with `smaps` → `jcmd VM.native_memory` (JDK copied into the JRE container) → `strace`
→ `bpftrace sys_enter_mmap /len > 1 TB/` on restart → `lbug::storage::VMRegion`.
Fix: try-with-resources everywhere + `LADYBUGDB_BUFFER_POOL_MB` (default 256) +
`LadybugDbSmokeTest.closedQueryResultsMustNotGrowNativeMemory`.

### 2. DB connection held across the LLM call — pool 60 caps ~250 sessions

`ChatService.processMessage` is one `@Transactional`; the connection stays checked out for
the whole turn (embedding + RAG + ~9 s LLM + persistence). `hikari_active` tracks
`mock_inflight` 1:1. With pool 60, ~300 sessions at talk cadence queue on Hikari (30 s
`connectionTimeout`) and fail; every timeout also fires the "LLM provider is failing" alert
(`Could not open JPA EntityManager`). Pool 200 removes the cap through 500 sessions.

Options: (a) `DB_POOL_MAX` 60 → 150–200 in PROD + Postgres `max_connections` accordingly
(cheap, done on DEV via `IM_DB_POOL_MAX` / `IM_PG_MAX_CONNECTIONS`); (b) the right fix —
split the turn into persist-user-message tx → RAG + LLM outside any tx → persist-answer tx,
so a turn holds a connection for milliseconds, not seconds. (b) is a refactor of a 750-line
service with degraded/billing paths; not done in this study.

### 3. Embeddings on CPU — the host saturates around 8–10 messages/s

Every turn embeds the question through Ollama (`nomic-embed-text`, CPU, `NUM_PARALLEL=2`).
One call is ~50 ms idle, but at 500 sessions (~10 msg/s) Ollama pins 7 cores and turns queue
behind it (+4–12 s), holding DB connections meanwhile. 150 sessions ≈ 3–4 msg/s stays well
inside. Mitigations if ever needed: cache question embeddings (talk traffic repeats a lot),
or move embeddings off the app host / to an API.

### Not a bottleneck up to 500 sessions

Java heap (peak used < 600 MB of 3 GB), non-heap (~230 MB), platform threads (33 — virtual
threads doing their job), Tomcat, Postgres itself (CPU ≤ 43 %), per-IP rate limit (opened
for the test), free-tier row lock (tenant is unlimited, like PROD tenant 1).

## What this means for the next talk

- With 1.92.1+ in PROD the app itself sustains **≥ 500 simultaneous sessions** on this
  host (pool 150+). Without it, ~60 sessions / ~550 messages kill it again.
- The ceiling is still the CLI-backed LLM proxies (~6 concurrent calls each, no queue):
  ~80 answers/min ≈ **~50 sessions** at talk cadence. Phase B (real proxies, ≤ 30 VUs,
  ~150 requests) is what calibrates `INTERVIEWME_LLM_MAX_CONCURRENT` (currently 20, above
  proxy capacity → excess dies on the 45 s read-timeout instead of waiting in the app gate).

## Raw data

`out/` (gitignored, local): `run-<vus>-<ts>.{json,csv,log}` per step; `region.log` is the
10 s RSS + native-region sampler used to catch the leak.

## Phase B — real proxies (claude-proxy + codex-proxy), 2026-09-28 04:05–04:35 CEST

DEV at PROD size, `AI_ROUTING_PROVIDERS=openai,codex`, LB 2:1, failover on, read-timeout
45 s. 3–4 messages per session, 5–10 s think time (talk cadence compressed). ~300 real
requests in total.

| Run | Gate | Sessions | Failed (degraded) | p50 / p90 | claude ok/calls | codex ok/calls | Note |
|---|---|---|---|---|---|---|---|
| B1 | 20 | 10 | 0 % | 10.8 s / 53 s | 29/46 | 39/39 | 17 claude timeouts saved by codex failover |
| B2 | 20 | 20 | **64 %** | 90 s / 90 s | 0/49 | 16/56 | both proxies dead: 32 `claude --print` + 38 `codex exec` **orphans**, 2.5 GB RSS |
| B3 | 20 | 10 | 0 % | 11.9 s / 41 s | 36/40 | 22/24 | proxies patched, 0 orphans |
| B4 | 20 | 20 | 47 % | 87 s / 90 s | 19/54 | 16/52 | 0 orphans; CLIs collapse past ~8–10 concurrent |
| B5 | **10** | 20 | **16 %** | 43 s / 122 s | 31/50 | 27/39 | excess waits in the app gate (0 gate timeouts) instead of dying at the proxy |

### 4. Orphaned CLI subprocesses — the cascade (fixed on the host)

When the app gives up at 45 s, claude-proxy's **non-streaming** handler did not kill the
`claude --print` subprocess (only the streaming handler did), and codex-proxy had no
disconnect handling at all. Every timeout left a CLI running for minutes, each holding a
Max-plan slot and ~80 MB — so the next requests hung behind them and the whole thing
snowballed (B2). Same signature as the talk at 16:46–16:50.

Host patches (backups + rollback in `~/security-evidence/backups/rollback-proxy.sh`):
`routes.js` non-streaming `res.on("close") → subprocess.kill()`, `manager.js` SIGTERM →
SIGKILL escalation after 5 s, `codex-proxy.js` kill on close + `killSignal: SIGKILL`,
plus `cli-reaper.timer` (systemd, every 30 s: TERM > 170 s, KILL > 200 s). Verified: an
aborted call leaves no process after 7 s; B3/B4/B5 ran with 0 orphans.
**`npm i -g claude-max-api-proxy` wipes the routes/manager patch** — same caveat as MODEL_MAP.

### 5. The CLI ceiling, measured

With orphans gone, both CLIs still degrade sharply above ~8–10 concurrent calls: Claude
goes from 7 s to 30–50 s, codex returns empty output (`codex exec failed code=0`). Sustained
capacity of the pair ≈ **35–40 answers/min**. At talk cadence (one question every ~40 s per
visitor, ~9 s answers) that is **~25–30 simultaneous sessions with no queueing**, ~50 with
queueing at the app gate. Nothing app-side changes this — only an API key does.

Recommended PROD settings (from B5): `INTERVIEWME_LLM_MAX_CONCURRENT=10` (excess queues in
the app, up to the 45 s gate timeout, instead of spawning CLIs that will time out and then
be *re-run* on the other provider — a timeout doubles the load), `AI_LB_WEIGHTS=1,1` (codex
was faster and steadier under concurrency), `AI_CLIENT_READ_TIMEOUT_MS=60000` (Claude's
tail under load is 30–50 s; aborting at 45 s wastes the slot and re-runs the call).
