# ADR-001: Graph Database Selection

## Date
2026-04-29 (initial draft) · 2026-05-02 (rewritten to match implemented decision)

## Status
Accepted

> **Note:** A previous revision of this ADR recorded "Neo4j" as the chosen
> backend, but the implementation under `backend/src/main/java/com/interviewme/graph/`
> and `ai-chat/src/main/java/com/interviewme/aichat/service/GraphRagService.java`
> was written against **LadybugDB** (`com.ladybugdb:lbug`). This document
> reflects the decision the code actually executed.

## Context

The Interview Me platform needs a graph database to complement PostgreSQL for storing and querying:
- Connections between Skills (relations: `SIMILAR_TO`, `REQUIRES`, `BELONGS_TO`)
- Connections between Skills ↔ JobExperience ↔ ExperienceProject
- Tags and domains as nodes
- Semantic matching via graph traversal (N-hop)
- Graph-aware RAG (`GraphRagService`)

The existing stack is Spring Boot 3.4 + PostgreSQL (with pgvector for embeddings) + LangChain4j. We need a graph layer that integrates with this Java/JVM ecosystem and survives the Docker-Compose-on-a-single-VM topology of both DEV (`others/docker/compose.yaml`) and PROD (`docker-compose.yml`).

## Decision

We chose **LadybugDB** (`com.ladybugdb:lbug`, version pinned in `gradle.properties` as `ladybugDbVersion`), the actively maintained MIT successor of the archived KùzuDB. It runs **embedded inside the application JVM** — there is no separate database container. Persistence lives in a single file under `LADYBUGDB_PATH=/app/data/graph.lbug`, mounted from a Docker volume (`interview-me-prod-graph-data` / `interview-me-dev-graph-data`).

## Rationale

### Why LadybugDB

1. **Embedded model fits our deployment** — Single-VM Docker Compose with one Spring Boot container. Adding a second graph-DB container (Neo4j) would have meant another ~500MB of resident memory and another network hop, on a VM that already hosts Postgres + Ollama + the app + nginx.
2. **Cypher dialect** — LadybugDB inherits Kùzu's openCypher-compatible query surface. Queries written today (`MERGE (s:Skill ...) SET ...`, `MATCH ... -[:SIMILAR_TO]-> ...`) are portable to Neo4j with minimal rework, except for the `CREATE NODE TABLE` / `CREATE REL TABLE` schema DDL which is Kùzu/LadybugDB-specific.
3. **JVM-native via JNI** — The `com.ladybugdb:lbug` artifact ships a native binding usable from any Spring `@Configuration` (`LadybugDbConfig.java`). No subprocess, no extra Docker network, no separate auth/ACL surface to maintain.
4. **MIT license** — Same license as the InterviewMe project. No GPL/AGPL contagion concerns.
5. **Maven Central availability** — Resolves cleanly today (verified 2026-05-02 via `./gradlew :backend:compileJava`).

### Alternatives Rejected

#### Neo4j Community Edition
- **Pros:** Industry standard, largest community, official Spring Data integration, mature tooling (Browser, APOC).
- **Cons:** GPLv3 (non-distribution use is fine, but mental tax), separate Docker container with its own resident memory and bolt port, additional health-check/network complexity, and the operational footprint is heavy for a graph that we expect to stay under ~100K nodes.
- **Rejected because:** the operational and memory cost of a second DB container did not justify the marginal feature gain over an embedded engine; we kept Neo4j as the **documented fallback** if LadybugDB stops being viable (see ADR-002).

#### FalkorDB (Redis-based, Cypher-compatible)
- **Pros:** Lightweight, Apache 2.0, Redis-familiar ops.
- **Cons:** Adds a Redis dependency the project does not otherwise need, smaller community, less mature Cypher coverage.
- **Rejected because:** introducing Redis purely as a graph engine is a large surface for a small feature.

#### Kùzu (the original)
- **Pros:** Same embedded model, same Cypher dialect, same JVM bindings.
- **Cons:** **Project archived October 2025.**
- **Rejected because:** unmaintained upstream. LadybugDB is the community fork that picked up active development from the same codebase — choosing LadybugDB *is* choosing Kùzu's design, just on a maintained fork.

## Consequences

### Positive
- **One fewer container** in both compose files. Docker compose, deploy, restart, and health-check surfaces are smaller.
- **Embedded latency** — graph queries are in-process, not over Bolt.
- **Cypher portability** — escape hatch to Neo4j exists. Business-logic Cypher strings stay openCypher-compatible; the rewrite is moderate and mostly mechanical (driver swap + DDL rewrite + result-set API rewrite, since `Connection`/`QueryResult`/`FlatTuple` are LadybugDB types that have no Neo4j equivalent).
- **License clarity** — MIT throughout the stack.

### Negative / Risks
- **Young fork.** LadybugDB picked up where Kùzu left off in late 2025. Upstream activity is real but smaller than Neo4j's. Mitigation: every Cypher query in the codebase stays as standard openCypher as possible. Avoid LadybugDB-specific extensions inside business code.
- **Native binding (JNI) is part of the JVM process.** A native-side fault can take down the entire Spring Boot container, not just a graph query. A SIGSEGV during the LadybugDB native cleanup path on JVM shutdown has been observed in adjacent projects (cartographer-mcp); the indexing itself completes correctly, but `docker compose down` may show a non-zero exit code from the native cleanup. This is cosmetic but worth noting in incident triage.
- **PROD heap headroom is tight.** `docker-compose.yml` sets `mem_limit: 1024m` and `JAVA_TOOL_OPTIONS=-Xms256m -Xmx768m`. LadybugDB's native side allocates **off-heap**, so the native component competes with the 256MB headroom that the JVM leaves for non-heap usage. See ADR-002 for the proposed mitigation.
- **No clustering / no HA.** Single-file embedded engine. Backup strategy is "copy the file". This is acceptable at our current scale.
- **No graph browser UI.** Inspecting the graph requires hitting `Connection` from a service or a dev-only endpoint. We accept this for now.

## Implementation

- Driver: `com.ladybugdb:lbug:${ladybugDbVersion}` (declared in `backend/build.gradle.kts:50` and `ai-chat/build.gradle.kts:43`; version in `gradle.properties:2`).
- Config: `LadybugDbConfig.java` exposes `Database` and `Connection` beans, both lifecycle-managed via `@PreDestroy`.
- Schema bootstrap: `GraphSchemaInitializer.java` runs at `@PostConstruct`, idempotent via `CREATE NODE/REL TABLE IF NOT EXISTS`.
- Sync surface: `GraphSkillSyncService` writes from PostgreSQL into the graph; `SkillExtractionService` and `SkillTaxonomySeedService` are the upstream callers; `GraphRagService` is the read-side consumer.
- Storage: `${LADYBUGDB_PATH:./data/graph.lbug}` (`application.yml:126-127`), mapped to `/app/data/graph.lbug` in both compose files via the `*-graph-data` named volume.
- Smoke test: `LadybugDbSmokeTest` exercises node creation, `SIMILAR_TO`, and `REQUIRES*1..2` traversal against a `@TempDir` database.

## Re-evaluation Triggers

Re-open this ADR if **any** of the following becomes true:

1. LadybugDB upstream stops releasing for ≥ 6 months **and** an open security issue affects the project.
2. The graph exceeds ~250K nodes / 1M relationships and embedded performance degrades beyond acceptable for skill matching.
3. We need clustering / read replicas for the graph workload (would imply Neo4j or a managed alternative).
4. Native crashes (SIGSEGV) appear during normal runtime — not just on shutdown — and impact app uptime.

## Related

- ADR-002 (planned) — operational hardening for the embedded graph layer (heap budget, fallback plan, backup of the `.lbug` file).
- Feature spec: `.ai/feature/int-008_graph-db-setup-adr.md`.
- Cypher portability boundary: **business-logic Cypher strings** (in `GraphSkillSyncService`, `GraphRagService`, etc.) must stay openCypher-compatible. **Driver API surface** (`com.ladybugdb.{Database,Connection,QueryResult,FlatTuple}`) is LadybugDB-specific by construction and is the part that gets swapped wholesale on fallback. **DDL** (`CREATE NODE TABLE` / `CREATE REL TABLE`) is LadybugDB-specific and is confined to `GraphSchemaInitializer`.
