# Tasks 042 — RAG Strategy Selector

- [x] T-001 `RagStrategy` enum + lenient parse (`ai-chat/model`)
- [x] T-002 `RagDebugInfo` DTO; `ChatRequest.ragStrategy`; `ChatResponse.ragDebug` (+ compat ctors)
- [x] T-003 `RagService`: `retrieveWithStrategy` dispatch; `retrieveHybrid(boolean rerank)`;
      `retrieveHybridGraphRerank`; per-strategy failure → simple-vector fallback
- [x] T-004 `ChatService`: parse strategy, time retrieval, attach debug info to response
- [x] T-005 `BasicHybridRerankRagService` (didactic reference, `service/reference`) + unit test
- [x] T-006 Frontend types/api/hook: `ragStrategy` request field + `ragDebug` on messages
- [x] T-007 `ChatWidget`/`ChatPanel`: test-mode strategy selector (MUI Select)
- [x] T-008 `ChatMessageBubble`: debug caption; `PublicProfilePage`: `?test_mode=true` wiring
- [x] T-009 i18n en/pt-BR `testMode.*` keys
- [x] T-010 Verify: backend compile + ai-chat tests + affected backend tests; `tsc --noEmit`; lint
- [x] T-011 Bump 1.76.0 (gradle.properties + package.json)
- [ ] T-012 Deploy DEV + smoke + manual strategy comparison (owner — Linux box workflow)
