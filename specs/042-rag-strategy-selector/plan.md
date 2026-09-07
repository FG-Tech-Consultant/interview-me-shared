# Plan 042 — RAG Strategy Selector

## Backend (`ai-chat` + `backend` modules)

1. **`RagStrategy` enum** (`aichat.model`) — 5 values + lenient `fromString` (unknown → null).
2. **`RagService`**:
   - `retrieveWithStrategy(tenantId, question, strategy)` — public dispatch via switch;
     any strategy failure falls back to `retrieveWithFallback` (never throws to chat).
   - Refactor `retrieveHybrid(tenantId, question)` → `retrieveHybrid(tenantId, question, boolean rerank)`
     (existing fallback chain keeps rerank=true).
   - New `retrieveHybridGraphRerank` = hybrid + re-rank + graph context string (no
     multi-query/HyDE/compression).
3. **DTOs** (`aichat.dto`):
   - `ChatRequest` + optional `ragStrategy` (`@Size(max=40)`), 3-arg compat constructor.
   - `RagDebugInfo(strategy, retrievalMs, contextChars)` record.
   - `ChatResponse` + trailing `ragDebug` component; 4-arg and 5-arg compat constructors;
     `degraded(...)` factory passes null.
4. **`ChatService.processMessage`** — parse strategy; time the retrieval call; when a
   strategy was explicitly requested, attach `RagDebugInfo` to the success response.
5. **Reference class** `aichat.service.reference.BasicHybridRerankRagService` — linear
   didactic hybrid+rerank (Postgres FTS + pgvector + inline RRF + inline LLM scoring),
   `@Service` but not referenced by the pipeline; pure fusion/parsing parts are
   package-private statics for unit testing without Spring.

## Frontend (`src/frontend`)

- `types/chat.ts`: `RAG_STRATEGIES` const + `RagStrategy` type + `RagDebugInfo`;
  `ragDebug` on `ChatResponse`/`ChatMessageDisplay`.
- `chatApi.sendMessage(..., ragStrategy?)` — includes field only when set.
- `useChat(slug, profileName, visitorToken, ragStrategy?)` — forwards strategy, copies
  `response.ragDebug` onto the assistant message.
- `ChatWidget` + `ChatPanel`: `testMode` prop → compact MUI `Select`
  (`data-testid="rag-strategy-select"`) under the header; state defaults `ADVANCED_FULL`.
- `ChatMessageBubble`: monospace caption `STRATEGY · Nms · M chars`
  (`data-testid="rag-debug-info"`) when `ragDebug` present.
- `PublicProfilePage`: `testMode = searchParams.get('test_mode') === 'true'` → prop.
- i18n: `chat.json` (en, pt-BR) `testMode.*` keys (pt-BR file convention: ASCII, no accents).

## Tests / verification

- `BasicHybridRerankRagServiceTest` (ai-chat): RRF fusion ordering (doc in both lanes wins),
  LLM score parsing, stable RRF order when scoring fails.
- Existing `ChatServiceTest` / `PublicChatControllerTest` keep compiling via compat
  constructors (3-arg `ChatRequest`).
- Compile: `./gradlew :backend:classes :sboot:compileJava :ai-chat:classes :billing:classes -x test`.
- Frontend: `npx tsc --noEmit` + `npm run lint`.
- Manual DEV validation for the live comparison (LLM required).

## Versioning

MINOR → `1.76.0` in `src/gradle.properties` + `src/frontend/package.json`.
