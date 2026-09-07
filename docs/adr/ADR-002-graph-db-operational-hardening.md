# ADR-002: Operational Hardening for the Embedded Graph DB

## Date
2026-05-02

## Status
Accepted

## Context

ADR-001 selected **LadybugDB** as the graph backend, embedded inside the Spring Boot JVM. The embedded model is a deliberate trade-off: simpler deployment, lower latency, no extra container. The cost is that operational risks that would normally be isolated to a separate database container now live inside the application process.

Three concrete risks were identified during the rewrite of ADR-001:

1. **PROD heap headroom is tight.** `docker-compose.yml` sets `mem_limit: 1024m` and `JAVA_TOOL_OPTIONS=-Xms256m -Xmx768m`. That leaves ~256MB for everything that is not the heap: JVM metadata, code cache, Netty/Tomcat NIO buffers — and now LadybugDB's native off-heap allocations. DEV runs `Xmx 1024m` in `mem_limit 1500m` (`others/docker/compose.yaml:31`) and is comfortable; PROD is the squeezed one.
2. **Native crash on shutdown.** The LadybugDB native binding has been observed to SIGSEGV during JVM shutdown teardown in adjacent projects on the same version family. The crash is in the native cleanup path; persisted data is not corrupted, and the indexing/query work itself completes correctly. But it pollutes logs and produces non-zero exit codes from `docker compose down`.
3. **Single-file persistence with no clustering.** The graph is one file at `LADYBUGDB_PATH=/app/data/graph.lbug`, on one Docker volume. There is no built-in replication.

This ADR records what we are doing about each.

## Decision

We accept all three risks and mitigate them as follows:

### 1. PROD heap budget

We **do not** raise the PROD `Xmx` immediately. Instead, we add observability:

- Track resident-memory of the `interview-me-prod-app` container (via the existing nginx host's monitoring) and correlate with traffic.
- Add a startup log line (one-time, on `GraphSchemaInitializer`) reporting the count of node tables and the size of `graph.lbug` on disk, to make memory-vs-graph-size correlation observable from logs.
- **Trigger to revisit:** if the `mem_limit: 1024m` is hit (OOM kill, container restart loop) **or** if the graph file grows past ~50MB, raise both `mem_limit` and `Xmx` in PROD compose proportionally and re-test. Do this in a dedicated PR with version bump, not silently.

### 2. Native crash on shutdown

We **do not** attempt to suppress the SIGSEGV. We document it:

- Treat non-zero exit during `docker compose down` as expected if the only error in logs is the native cleanup SIGSEGV after `Shutting down LadybugDB...` is logged from `LadybugDbConfig.cleanup()`.
- Anything else — exit failures during runtime, mid-request crashes, segfaults that prevent successful indexing — is **not** expected and constitutes an incident.
- If a stable LadybugDB release with the cleanup fix is published, bump `ladybugDbVersion` in `gradle.properties` and re-test.

### 3. Persistence and fallback

- **Backup:** the `interview-me-prod-graph-data` volume is part of the host's existing backup scope (alongside `interview-me-prod-pg-data`). The graph file is regenerable from PostgreSQL via `SkillTaxonomySeedService` + `GraphSkillSyncService.syncSkill()` if lost — so this is a recovery convenience, not a data-loss risk.
- **Fallback to Neo4j is documented, not coded.** Three surfaces are LadybugDB-specific today and would need to be touched on fallback:
  1. **DDL** (`CREATE NODE TABLE`, `CREATE REL TABLE`) — confined to `GraphSchemaInitializer.java`.
  2. **Driver API** (`com.ladybugdb.{Database,Connection,QueryResult,FlatTuple}`) — used in `LadybugDbConfig`, `GraphSchemaInitializer`, `GraphSkillSyncService`, and `GraphRagService`. This is the bulk of the rewrite; `FlatTuple` and `QueryResult.getNext().getValue(0)` semantics have no direct Neo4j-driver equivalent and must be rewritten against `org.neo4j.driver.Result` / `Record`.
  3. **Compose** — add a `neo4j:5-community` service, bind 7687 to 127.0.0.1, plumb credentials.
  Business-logic Cypher *strings* (MERGE, MATCH, traversals) stay openCypher-compatible and need only minor adjustments (e.g., aggregation-with-variable-length-path semantics differ subtly between Kùzu/LadybugDB and Neo4j 5.x). The graph is regenerable from PostgreSQL via `SkillTaxonomySeedService` + `GraphSkillSyncService`, so no data migration is needed. Estimated 1–2 weeks.

## Consequences

### Positive
- Operational risks are named, measurable, and have explicit triggers for action.
- Future contributors know exactly what is "noise" (shutdown SIGSEGV) vs. "signal" (any other crash).
- The fallback plan keeps the team honest about query portability — no LadybugDB-specific business logic.

### Negative
- We are not pre-emptively hardening (e.g., raising PROD heap before it bites). This is a deliberate "wait for signal" stance.
- Adding observability is on the to-do list, not done in this ADR.

## Action items

- [ ] Add resident-memory dashboard for `interview-me-prod-app` (or add `actuator/metrics` scrape if not already present).
- [ ] Add startup log line in `GraphSchemaInitializer` reporting graph-file size and node-table count.
- [ ] Verify the host's volume backup includes `interview-me-prod-graph-data`.
- [ ] Document the "shutdown SIGSEGV is expected" behavior in the runbook (when the runbook exists).

## Related

- ADR-001 — Graph Database Selection (LadybugDB, with re-evaluation triggers).
- `LadybugDbConfig.java` — bean lifecycle, `@PreDestroy` cleanup.
- `docker-compose.yml` (PROD) and `others/docker/compose.yaml` (DEV) — `mem_limit` and `JAVA_TOOL_OPTIONS` differences.
