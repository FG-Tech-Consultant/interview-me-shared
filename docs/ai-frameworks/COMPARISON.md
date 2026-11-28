# Comparação de frameworks de IA: manual vs LangChain4j vs Spring AI

> **Status:** revisão 1.1.0 (C-023, 2026-10-11). Os guardrails são só texto de prompt nos três branches, e a paridade de comportamento com `c40dbcf` está provada pelos gates do `tooling/ai-parity/` (ver [Como verificamos](#como-verificamos)). A primeira versão (C-015, 2026-10-10) foi escrita a partir dos relatórios WP-INTEG. Onde a revisão mudou o encanamento, a seção traz uma nota **Revisão 1.1.0**.
> **Spec:** [`specs/053-ai-framework-variants/spec.md`](../../specs/053-ai-framework-variants/spec.md) · **Plan:** [`plan.md`](../../specs/053-ai-framework-variants/plan.md) · **Tasks:** [`tasks.md`](../../specs/053-ai-framework-variants/tasks.md)
> **Branches:** `main` (referência manual) · `impl/langchain4j` (LangChain4j 1.22.0 / módulos beta 1.22.0-beta32) · `impl/spring-ai` (Spring AI 1.1.8). Ponto de fork: `b43af28`. Referência de comportamento: `c40dbcf`.
> **Regra de dados:** todo trecho e exemplo aqui é sintético (`Candidate Alpha (tenant 1)`, `Candidate Beta (tenant 2)`, `alpha@example.test`). Neste repositório, este arquivo é idêntico byte a byte em `impl/langchain4j` e `impl/spring-ai`.
> **Neste repositório (revisão 1.1.0-priv, 2026-10-11).** O texto foi escrito no repositório snapshot (`interview-me-shared`, `main` `ce21a77`), onde a referência é `c40dbcf` (= `629e7bc` aqui). Aqui a referência de comportamento é o **`main` deste repositório (v1.93.0, `3204697`)**, que tem 16 commits a mais: os blocos de guardrail EVIDENCE ANCHORING / CANDIDATE REPRESENTATION da Spec 052 (V2/V3), o fix de handles do LadybugDB e os alertas por ambiente. Os branches são o `main` e os dois impl; cada impl é o `main` + as costuras neutras da Spec 053, os testes de contrato e o harness (cada impl com a sua cópia) + a mudança do seu framework, e o `main` entra em cada um por merge direto. Durante o port, em 2026-10-11, existiu um branch intermediário só com as costuras (`ai/053-base`), removido no mesmo dia; os commits dele vivem dentro dos dois impl, e a coluna "seams sem framework (branch intermediário, removido)" das tabelas abaixo registra as medições feitas nele. Onde o texto fala de `main`, leia "o encanamento manual"; os números contra o `main` daqui estão nas subseções **Neste repositório** de [Placar](#placar-scorecard), [Guardrails](#12-guardrails-c14), [Paridade](#paridade-de-comportamento) e [Como verificamos](#como-verificamos). Detalhes do port: [`port-plan.md`](../../specs/053-ai-framework-variants/port-plan.md).
>
> **Sync de 2026-11-26: a referência agora é o `main` v1.99.0 (`e52ad41`).** Os 42 commits do `main` desde `087254a` (v1.93.0) entraram nos dois impl por merge direto: LlmResponseGuard (v1.93.1), índice de carreira e bloco de integridade da conversa (Spec 054), ledger de uso e preços do fhg-kit, export para o ai-ledger (Spec 056), gate de test-mode (Spec 055), painel de IA (Spec 057), juiz RAGAS de outra família (Spec 058), Jev guard (Spec 059) e `jev_replay` (Spec 060). Os números desse sync estão nas subseções **Neste repositório (contra o `main` v1.99.0)**; as de v1.93.0 ficam como histórico. Os gates 1–4 passaram nos dois impl contra o v1.99.0.
>
> **Sync de 2026-11-28: a referência agora é o `main` v1.100.1 (`c430dea3`).** Entraram nos dois impl, por merge direto, a Spec 061 (v1.100.0: espanhol como terceiro idioma da interface; o chat conversa só em pt/en/es, com o bloco de prompt LANGUAGE POLICY, o lembrete de idioma no turno e o veredito `unsupported_language` do Jev guard; `promptTemplateHash` `375dbbcf3f35`) e a v1.100.1 (textos legais v1.4 nos três idiomas, `Profile.locale` gravado a partir do idioma da interface, nulo = desconhecido). O harness foi regravado a partir do `main` e os gates 1–4 passaram nos dois impl; os números estão nas subseções **Neste repositório (contra o `main` v1.100.1)**.

## Sumário

- [Como ler este documento](#como-ler-este-documento)
- [Veredito resumido](#veredito-resumido)
- [Placar (scorecard)](#placar-scorecard)
- [Preocupação por preocupação](#preocupação-por-preocupação)
  - [1. Acesso a modelos, proxy OpenAI-compatível e BYOK (C1, C2, C3)](#1-acesso-a-modelos-proxy-openai-compatível-e-byok-c1-c2-c3)
  - [2. Resiliência: roteamento, failover, gate e classificação de erro (C4, C21)](#2-resiliência-roteamento-failover-gate-e-classificação-de-erro-c4-c21)
  - [3. Embeddings (C5)](#3-embeddings-c5)
  - [4. Ingestão / chunking (C6)](#4-ingestão--chunking-c6)
  - [5. Isolamento multi-tenant (C7)](#5-isolamento-multi-tenant-c7)
  - [6. Híbrido BM25 + RRF (C8)](#6-híbrido-bm25--rrf-c8)
  - [7. Transformação de consulta: multi-query e HyDE (C9)](#7-transformação-de-consulta-multi-query-e-hyde-c9)
  - [8. Roteamento de consulta (C10)](#8-roteamento-de-consulta-c10)
  - [9. Rerank e compressão (C11)](#9-rerank-e-compressão-c11)
  - [10. Serviço de RAG: orquestração, estratégias e trace (C12)](#10-serviço-de-rag-orquestração-estratégias-e-trace-c12)
  - [11. System prompts e templates (C13)](#11-system-prompts-e-templates-c13)
  - [12. Guardrails (C14)](#12-guardrails-c14)
  - [13. Memória de chat (C15)](#13-memória-de-chat-c15)
  - [14. Streaming (C16)](#14-streaming-c16)
  - [15. Telemetria e uso de tokens (C17)](#15-telemetria-e-uso-de-tokens-c17)
  - [16. Saída estruturada e port legado (C18, C20)](#16-saída-estruturada-e-port-legado-c18-c20)
  - [17. Testes e fakes (C19)](#17-testes-e-fakes-c19)
- [O que continua custom nos dois branches](#o-que-continua-custom-nos-dois-branches)
- [Lacunas dos frameworks e contornos](#lacunas-dos-frameworks-e-contornos)
- [Dependências e versões](#dependências-e-versões)
- [Paridade de comportamento](#paridade-de-comportamento)
- [Como verificamos](#como-verificamos)
- [Custo de migração](#custo-de-migração)
- [Recomendação](#recomendação)

---

## Como ler este documento

Os três branches implementam **o mesmo produto** (chat público do perfil com RAG, chamadas estruturadas, BYOK, telemetria de custo) e passam pela **mesma bateria de testes de contrato** (`src/*/src/test/java/com/interviewme/contract/`, 11 classes, 137 testes, idênticas nos três branches). A API pública (controllers, DTOs, `ChatService`), o changelog Liquibase e `rag-instructions.json` (`promptTemplateHash`) não mudam. A diferença está só no encanamento de IA.

- **main**: tudo escrito à mão sobre `RestClient` (um cliente HTTP por provedor), RAG em serviços Spring, LangChain4j 1.11 usado apenas para o roteador de consultas.
- **impl/langchain4j**: modelos, ingestão, retrievers, agregadores, memória e `AiServices` do LangChain4j. Pacotes `com.interviewme.aichat.lc4j.*` e `com.interviewme.lc4j.*`.
- **impl/spring-ai**: `ChatModel`/`ChatClient`, cadeia de advisors, `VectorStore`, módulo `spring-ai-rag` e `BeanOutputConverter` do Spring AI. Pacotes `com.interviewme.aichat.springai.*` e `com.interviewme.springai.*`.

Abreviações de caminho usadas nos trechos:

- `AC` = `src/ai-chat/src/main/java/com/interviewme/aichat`
- `BE` = `src/backend/src/main/java/com/interviewme`
- `SB` = `src/sboot/src/main/java/com/interviewme`

Os trechos foram copiados com `git show <branch>:<caminho>` de código que compila e passa nos testes em cada branch. Linhas irrelevantes foram cortadas e marcadas com `// ...`.

**Limites desta avaliação (leia antes da recomendação).** Desde a revisão 1.1.0, os três branches rodaram a suíte completa com Docker (Testcontainers), o cenário de paridade de payloads, o E2E (replay e live, este contra o modelo real via claude-proxy) e o eval da Spec 052. Os números estão em [Como verificamos](#como-verificamos). Continuam sem evidência: deploy em DEV, teste de carga e chamadas diretas aos provedores Anthropic e Gemini. Os corpos dessas chamadas são fixados só por testes unitários; o caminho exercido de ponta a ponta é o OpenAI-compatível do claude-proxy, mais os embeddings do Ollama via cassete.

---

## Veredito resumido

**LangChain4j cobre mais preocupações com peças prontas** (fusor RRF, roteador de consultas por LLM, `ScoringModel` + agregador de rerank, `EmbeddingStoreIngestor`, `PromptTemplate` de passada única, exceções HTTP tipadas; a API de guardrails existe, mas não é usada desde a 1.1.0). **Spring AI se encaixa melhor no estilo Spring** (cadeia de advisors com ordem explícita, contexto por requisição em vez de thread-local, `ChatMemoryRepository`), mas faltam-lhe várias peças de RAG avançado e a 1.1.x expõe o status HTTP só no texto da exceção.

O dado mais importante não favorece nenhum framework: **as duas migrações praticamente dobraram o código de encanamento de IA** (~2,5 mil linhas no main → ~4,7 mil no LangChain4j e ~5,1 mil no Spring AI, ver [Placar](#placar-scorecard)). O motivo é a exigência de paridade byte a byte com o main (ordem de RRF, texto do prompt, trace, linhas de uso, fallbacks). Grande parte do código novo é cola para fazer o framework se comportar exatamente como o código manual já se comportava. A revisão 1.1.0 reforçou isso. Para o payload enviado ao modelo ficar idêntico ao do `main`, os dois branches precisaram de uma camada que desfaz o formato padrão do framework no fio: `RequestShapeHttpClient` + `RestEmbeddingModel` no LangChain4j (250 linhas) e `MainWireBodyInterceptor` + `WireCompatibleEmbeddingModel` no Spring AI (188 linhas).

| # | Preocupação | Vencedor | Motivo em uma linha |
|---|---|---|---|
| C1 | Acesso multi-provedor | LangChain4j | Builders diretos; Spring AI precisou sobrescrever paths e dividir a versão da URL do Gemini |
| C2 | Proxy OpenAI-compatível (claude-proxy :3457/v1) | LangChain4j | `baseUrl(..)` funciona como no main; Spring AI geraria `/v1/v1/chat/completions` sem `completionsPath` |
| C3 | BYOK | Empate | Fábrica + cache Caffeine custom nos dois; nenhum framework tem "modelo por usuário" |
| C4 | Resiliência / roteamento / failover / gate | LangChain4j | Mesmo roteador custom nos dois, mas LC4j tem exceções tipadas; Spring AI depende do texto da mensagem fora dos `RestClient` |
| C5 | Embeddings | Empate | Modelos de embedding prontos nos dois; prefixo nomic custom nos dois |
| C6 | Ingestão / chunking | LangChain4j (leve) | `EmbeddingStoreIngestor` pronto; Spring AI usa só o formato ETL (funções compostas) |
| C7 | Retrieval vetorial com isolamento de tenant | Empate | Adaptadores de store custom e fail-closed nos dois; LC4j checa tenant também na expansão de pai |
| C8 | Híbrido BM25 + RRF | LangChain4j | `ReciprocalRankFuser` pronto; Spring AI não tem joiner RRF |
| C9 | Multi-query, HyDE | Empate | Expansor pronto embrulhado nos dois; HyDE custom nos dois |
| C10 | Roteamento de consulta | LangChain4j | `LanguageModelQueryRouter` pronto; Spring AI não tem `QueryRouter` |
| C11 | Rerank / compressão | Empate | LC4j usa SPI pronto mas precisa "moldar" scores; Spring AI é custom porém direto |
| C12 | Orquestração de RAG + estratégias + trace | LangChain4j | `DefaultRetrievalAugmentor` roda no caminho quente; no Spring AI o advisor stock só roda em teste |
| C13 | System prompts / templates | LangChain4j | `PromptTemplate` é byte-exato e não re-escaneia valores; Spring AI precisou de renderer próprio |
| C14 | Guardrails | Empate (não usado) | Só texto de prompt nos três (1.1.0); a API `@Experimental` do LC4j e os advisors do Spring AI ficam como referência |
| C15 | Memória / histórico | Spring AI | `ChatMemoryRepository` encaixa direto; LC4j precisou de um store de turno sobreposto |
| C16 | Streaming | LangChain4j (leve) | `TokenStream` via `AiServices`; no Spring AI o stream pula os `CallAdvisor`s |
| C17 | Uso de tokens / telemetria / custo | Spring AI | Advisor devolve a resposta rastreada no contexto; LC4j não devolve o provedor servido ao chamador |
| C18 | Saída estruturada | Empate | Ambos caem nos parsers do main em metade dos chamadores |
| C19 | Fake model / harness de caos | Empate | Port fiel nos dois |
| C20 | Port legado só-prompt | Empate | Adaptador apagado nos dois; peculiaridades legadas preservadas |
| C21 | Health / contrato de resiliência | Empate | Mesmo validador, health lê o registry |

Contagem: LangChain4j 9, Spring AI 2, empate 10 (na 1.0.0 o C14 contava para o LangChain4j).

---

## Placar (scorecard)

### Números

| | `main` | LangChain4j | Spring AI |
|---|---|---|---|
| Linhas de código do encanamento de IA (sem comentários e brancos) | ~2.490 (clientes HTTP, `ByokLlmClientFactory`, 5 serviços de RAG, `RagService`, `LlmRouterService`, `ManualProfileChatEngine`, `QueryRoutingConfig`, `FakeLlmClient`, `LlmClientAdapter`) | 4.419 em 66 arquivos `lc4j` + ~290 nos serviços-fachada = ~4.710 (1.0.0: 4.463 em 77) | 4.771 em 71 arquivos `springai` + ~295 nos serviços-fachada = ~5.070 (1.0.0: 4.735 em 73) |
| Camada de paridade de fio (desfaz o formato padrão do framework), 1.1.0 | — | 250 (`RequestShapeHttpClient`, `RestEmbeddingModel`) | 188 (`MainWireBodyInterceptor`, `WireCompatibleEmbeddingModel`) |
| Diff contra o `main` em `src/` (1.1.0) | — | 161 arquivos, +11.277 / −4.141 | 170 arquivos, +12.654 / −4.197 |
| Arquivos adicionados / apagados / modificados (1.1.0) | — | 98 / 28 / 35 | 104 / 28 / 38 |
| Classes de teste adicionadas / modificadas / apagadas (1.0.0) | — | 30 / 13 / 3 (+1 renomeada) | 30 / 15 / 4 |
| Suíte completa com Docker (Testcontainers), 1.1.0 | 1100 | 1246 | 1319 |
| Jars novos no bootJar | — | 12 jars, ~6,7 MB | 62 jars, ~30,5 MB (groovy, guava, protobuf, kotlin-stdlib, webflux/reactor, okhttp, google-genai…) |
| Tamanho do bootJar | ~117 MB | ~122 MB | ~146 MB |

**Neste repositório** (contra o `main` v1.93.0; o encanamento de IA dos impl é o mesmo do snapshot, mais a renderização dos blocos V2/V3):

| | `main` (`pmain`) | seams sem framework (branch intermediário, removido) | LangChain4j | Spring AI |
|---|---|---|---|---|
| Suíte completa com Docker (Testcontainers) | 948 (945 aprovados, 3 `@Disabled`) | 1117 de 1117 | 1263 de 1263 | 1337 de 1337 |
| Diff contra o `main` em `src/` | — | 102 arquivos, +5.813 / −549 (costuras, contratos) | 237 arquivos, +16.528 / −4.090 | 246 arquivos, +17.874 / −4.111 |
| Arquivos adicionados / apagados / modificados em `src/` | — | 57 / 0 / 45 | 153 / 26 / 58 | 159 / 26 / 61 |

**Neste repositório, sync com o `main` v1.99.0** (`e52ad41`, 2026-11-26; diff contado com `git diff --shortstat e52ad41 <branch> -- src/`):

| | `main` (`pmain`) | LangChain4j | Spring AI |
|---|---|---|---|
| Suíte completa com Docker (Testcontainers) | não rodada neste sync (o teste `AiLedgerExportChangesetIntegrationTest` sozinho: 5 de 6, a mesma falha abaixo) | 1465 testes, 1464 aprovados (ai-chat 373, backend 1050, linkedin 4, sboot 37 de 38); a única falha era do `main` e foi corrigida lá (`3abe27a1`, teste 6 de 6 depois do merge) | 1537 testes, 1537 aprovados (ai-chat 387, backend 1107, linkedin 4, sboot 39), já com a correção do teste no `main` (`3abe27a1`); só as 3 classes substituídas faltam |
| Diff contra o `main` em `src/` | — | 242 arquivos, +17.167 / −4.184 | 251 arquivos, +18.506 / −4.212 |
| Arquivos adicionados / apagados / modificados em `src/` | — | 156 / 26 / 60 | 162 / 26 / 63 |

**Neste repositório, sync com o `main` v1.100.1** (`c430dea3`, 2026-11-28; diff contado com `git diff --shortstat c430dea3 <branch> -- src/`):

| | `main` (`pmain`) | LangChain4j | Spring AI |
|---|---|---|---|
| Suíte completa com Docker (Testcontainers) | 1184 testes, 1181 aprovados, 3 `@Disabled`, 0 falhas | 1510 de 1510 (ai-chat 375, backend 1093, linkedin 4, sboot 38) | 1582 de 1582 (ai-chat 389, backend 1150, linkedin 4, sboot 39) |
| Testes do `main` ausentes no branch | — | 25, só das 3 classes substituídas (`LlmRouterServiceRoutingTest` 12, `FakeLlmClientTest` 8, `LlmRouterServiceFakeDecoratorTest` 5); nenhum teste que passa no `main` falha | os mesmos 25; idem |
| Testes só do branch (todos verdes) | — | 344 | 416 |
| Diff contra o `main` em `src/` | — | 244 arquivos, +17.605 / −4.269 | 253 arquivos, +18.927 / −4.297 |
| Arquivos adicionados / apagados / modificados em `src/` | — | 157 / 26 / 61 | 163 / 26 / 64 |

As contagens de linha foram feitas com um contador Python (o `cloc` não está instalado), só código de produção, excluindo comentários e linhas em branco. Os números marcados 1.1.0 são das pontas dos branches depois da paridade; os jars e o tamanho do bootJar são da 1.0.0 (as dependências não mudaram).

### Notas de 1 a 5 (5 = melhor)

| Critério | `main` | LangChain4j | Spring AI | Comentário |
|---|---|---|---|---|
| Idiomaticidade (quanto do framework é de fato usado) | n/a | 3 | 2 | LC4j usa peças prontas em C8, C10, C11 e C12; no Spring AI essas são custom. Na 1.1.0 os dois perderam peças para manter o fio do `main`: multi-query, modelos de embedding e formato do corpo HTTP (1.0.0: 4 e 3) |
| LOC / tamanho | 5 | 3 | 2 | Os dois dobram o código para manter paridade |
| Controle / transparência | 5 | 3 | 3 | LC4j esconde comportamento em executores e `ConcurrentHashMap` (ordem perdida); Spring AI esconde no renderer ST, no `HashMap` do advisor e no status dentro da mensagem. Nos dois, a camada de fio reescreve o corpo depois do framework |
| Testabilidade | 3 | 4 | 4 | Os dois têm `ChatModel` fake e store em memória (`InMemoryEmbeddingStore` / `SimpleVectorStore`); o main só tinha fake de cliente |
| Segurança multi-tenant | 3 | 5 | 4 | Os dois falham fechado sem `tenant_id`; LC4j checa tenant também ao expandir pai; Spring AI pode divergir entre `TENANT_ID` e `FILTER_EXPRESSION` |
| Cobertura de provedores | 3 | 5 | 5 | Os dois dão acesso a dezenas de provedores; o main tem 4 escritos à mão |
| Maturidade / estabilidade de API | 4 | 3 | 3 | LC4j: pgvector e starters em beta, cadência rápida (a API de guardrails `@Experimental` deixou de ser usada). Spring AI: 1.1.x estável, mas a 2.x exige Boot 4 / Jackson 3. A camada de fio dos dois quebra em silêncio se um upgrade mudar o corpo |
| Integração com Spring | 4 | 3 | 4 | Spring AI usa `RestClient`, `RetryTemplate`, `ChatClient` e advisors; o auto-config foi desligado de propósito nos dois |

---

## Preocupação por preocupação

### 1. Acesso a modelos, proxy OpenAI-compatível e BYOK (C1, C2, C3)

**Arquivos**

- **main:** `AC/client/{OpenAiLlmClient, OpenAiCompatibleLlmClient, ClaudeLlmClient, GeminiLlmClient, OllamaLlmClient, LlmClientRegistry, LlmHttpTimeouts}`, `AC/byok/ByokLlmClientFactory` (234 linhas com 4 clientes BYOK internos).
- **lc4j:** `AC/lc4j/model/{ProviderModelFactory, ChatModelRegistry, ChatModelRegistryConfig, Lc4jHttpTimeouts, LlmMessageMapper}`, `AC/lc4j/byok/{ByokChatModelFactory, ByokModelCache}`.
- **springai:** `AC/springai/model/{ProviderModelFactory, ChatModelRegistry, ChatModelRegistryConfig, ProviderChatModel, ProviderInfo, ProviderKind, HttpTimeouts, NoRetry, LlmMessageMapper}`, `AC/springai/byok/{ByokChatModelFactory, ByokModelCache, ByokChatModel}`.

**main** — cada provedor é um `RestClient` com JSON montado em `Map` (`AC/client/OpenAiCompatibleLlmClient.java`):

```java
Map<String, Object> body = Map.of(
        "model", effectiveModel,
        "messages", messages,
        "max_tokens", request.maxTokens(),
        "temperature", request.temperature());
Map<String, Object> response = restClient.post()
        .uri("/chat/completions")
        .body(body)
        .retrieve()
        .body(Map.class);
List<Map<String, Object>> choices = (List<Map<String, Object>>) response.get("choices");
// ... extrai content e usage à mão, normaliza com OpenAiUsage.from(usage, messages)
```

**LangChain4j** — o mesmo endpoint é um builder (`AC/lc4j/model/ProviderModelFactory.java`):

```java
public static ChatModel openAi(String baseUrl, String apiKey, String model, List<ChatModelListener> listeners) {
    return OpenAiChatModel.builder()
            .httpClientBuilder(Lc4jHttpTimeouts.httpClientBuilder())
            .baseUrl(baseUrl)                       // http://host:3457/v1 funciona como no main
            .apiKey(apiKey == null || apiKey.isBlank() ? NO_KEY : apiKey)
            .modelName(model)
            .maxRetries(0)                          // failover é do roteador
            .logRequests(false).logResponses(false) // prompts têm texto de visitante
            .listeners(listeners)
            .build();
}
```

**Spring AI** — também um builder, mas foi preciso fixar os paths (`AC/springai/model/ProviderModelFactory.java`):

```java
public static OpenAiApi openAiApi(String baseUrl, String apiKey, RestClient.Builder restClientBuilder) {
    return OpenAiApi.builder()
            .baseUrl(baseUrl)
            .apiKey(apiKey(apiKey))                  // NoopApiKey quando vazio (proxy local)
            .completionsPath(OPENAI_COMPLETIONS_PATH) // "/chat/completions"; o default é /v1/chat/completions
            .embeddingsPath(OPENAI_EMBEDDINGS_PATH)
            .restClientBuilder(restClientBuilder)
            .build();
}
// Gemini: o SDK google-genai recebe host e versão separados,
// então "https://generativelanguage.googleapis.com/v1beta" é dividido em splitApiVersion(..)
```

BYOK, nos dois branches, é um `switch` sobre o provedor que reaproveita a mesma fábrica (`AC/lc4j/byok/ByokChatModelFactory.java`):

```java
return switch (spec.provider()) {
    case "openai" -> ProviderModelFactory.openAi(OPENAI_DEFAULT_BASE, spec.apiKeyAsString(), spec.model(), listeners);
    case "claude" -> ProviderModelFactory.anthropic(CLAUDE_DEFAULT_BASE, spec.apiKeyAsString(), spec.model(), listeners);
    case "gemini" -> ProviderModelFactory.gemini(GEMINI_DEFAULT_BASE, spec.apiKeyAsString(), spec.model(), listeners);
    case "custom-openai" -> ProviderModelFactory.openAi(requireBaseUrl(spec), spec.apiKeyAsString(), spec.model(), listeners);
    default -> throw new IllegalArgumentException("Unknown BYOK provider: " + spec.provider());
};
```

A versão Spring AI (`AC/springai/byok/ByokChatModelFactory.java`) é quase igual, embrulhando o resultado em `ByokChatModel(label, model, delegate)`.

**Prontos vs custom.** Provedores prontos nos dois: OpenAI, Anthropic, Gemini e Ollama. Continuam custom nos dois o registry de provedores (`ai.extra-providers`), a fábrica BYOK e o cache Caffeine por `configHash`. Os dois desligam retry (`maxRetries(0)` / `NoRetry.TEMPLATE`) e log de requisição.

**Diferenças honestas.**

- **Timeouts no BYOK.** No LangChain4j o BYOK passa a ter timeouts (connect 5 s / read 120 s), porque reaproveita `ProviderModelFactory`. O Spring AI mantém a paridade: sem timeouts, como os clientes BYOK do main. É um problema latente em main e Spring AI.
- **Gemini.** Spring AI 1.1.8 usa o SDK `google-genai` 1.37.0. O SDK funcionou sem conflito de Guava/Jackson, mas é o que traz boa parte dos ~30 MB extras.
- **Sondagem BYOK (`ByokConnectionProbe`).** Nos dois branches ela traduz as exceções do framework de volta para `HttpClientErrorException` / `HttpServerErrorException` / `ResourceAccessException`, para que `UserLlmConfigService` mantenha os mesmos códigos de erro na UI. É um shim de compatibilidade. No Spring AI, o fechamento do gate 8 (C-017) também converte qualquer outro `RestClientException` (status desconhecido, corpo ilegível) em `ResourceAccessException`, e o `catch` de `testConnection` ficou igual nos dois branches.

**Testes.** `ProviderModelFactory` e a fábrica BYOK são testados nos dois contra o stub HTTP do contrato (`OpenAiStubServer`). Há também testes de cache BYOK.

> **Revisão 1.1.0.** Os corpos de requisição dos dois branches passaram a ser os do `main`. Os modelos stock acrescentam campos (`stream: false`, blocos `[{type:text}]`, `tools: []`, `role` no `systemInstruction` do Gemini), e uma camada de transporte os remove: `RequestShapeHttpClient` no LangChain4j, `MainWireBodyInterceptor` no Spring AI. O BYOK do LangChain4j voltou a não ter timeout, como o `main`. "Sem timeout" vira `Integer.MAX_VALUE` ms, porque o LangChain4j aplica 15 s / 60 s quando o transporte não tem timeout. O `UserLlmConfigService` voltou a ser idêntico ao `main` nos dois branches.

**Veredito.** C1: LangChain4j. C2: LangChain4j. C3: empate.

### 2. Resiliência: roteamento, failover, gate e classificação de erro (C4, C21)

**Arquivos**

- **main:** `AC/service/LlmRouterService` (286 linhas: gate por semáforo, round-robin ponderado, failover de uma passada, curto-circuito do fake, rastreio de uso), `resilience/LlmErrorClassifier`.
- **lc4j:** `AC/lc4j/routing/{RoutingChatModel, Lc4jErrorClassifier, LlmCallContext}`; `AC/service/LlmRouterService` vira fachada (~140 linhas) com a mesma API mais `chatModel(provider, model)`.
- **springai:** `AC/springai/routing/{RoutingChatModel, SpringAiErrorClassifier, LlmAdvisorContext}`; `LlmRouterService` vira fachada sobre `ChatClient(RoutingChatModel)` com `UsageTrackingAdvisor` (ordem 0) e `FakeLlmAdvisor` (ordem 10).

O laço de failover é **o mesmo algoritmo nos três**. Nenhum framework oferece roteador multi-provedor com gate de concorrência, então o código migrou de um `LlmClient` para um decorator `ChatModel`:

```java
// main — AC/service/LlmRouterService.java
for (int i = 0; i < attempts; i++) {
    String provider = attemptOrder.get(i);
    LlmClient client = registry.get(provider);
    try {
        return invoke(client, tenantId, userId, requestKind, modelOverride, systemPrompt, history, LlmSource.PLATFORM_PROXY);
    } catch (LlmUnavailableException gateOrConfig) {
        throw gateOrConfig;                       // gate: capacidade global, terminal
    } catch (Exception e) {
        LlmErrorCategory category = LlmErrorClassifier.classify(e);
        publishFailureUnlessSynthetic(provider, client.getModel(), category, e.getMessage(), isLastAttempt);
    }
}
```

```java
// LangChain4j — AC/lc4j/routing/RoutingChatModel.java (implements ChatModel)
for (int i = 0; i < attempts; i++) {
    String provider = attemptOrder.get(i);
    ChatModel model = registry.get(provider);
    try {
        return attempt(ctx, provider, configuredModel, model, isOpenAi(model), request);
    } catch (LlmUnavailableException gateOrConfig) {
        throw gateOrConfig;
    } catch (Exception e) {
        LlmErrorCategory category = Lc4jErrorClassifier.classify(e);
        // ...
    }
}
```

```java
// Spring AI — AC/springai/routing/RoutingChatModel.java (implements ChatModel)
for (int i = 0; i < attempts; i++) {
    Attempt attempt = attemptFor(attemptOrder.get(i));
    try {
        return callThroughGate(attempt, prompt);
    } catch (LlmUnavailableException gateOrConfig) {
        throw gateOrConfig;
    } catch (Exception e) {
        LlmErrorCategory category = SpringAiErrorClassifier.classify(e);
        // ...
    }
}
```

A diferença real está na **classificação de erro**. O LangChain4j tem hierarquia de exceções tipada (`AC/lc4j/routing/Lc4jErrorClassifier.java`):

```java
if (t instanceof RateLimitException) return LlmErrorCategory.RATE_LIMIT_QUOTA;
if (t instanceof AuthenticationException) return LlmErrorCategory.AUTH;
if (t instanceof InternalServerException) return LlmErrorCategory.SERVER;
if (t instanceof ModelNotFoundException || t instanceof InvalidRequestException) return LlmErrorCategory.CLIENT;
if (t instanceof HttpException http) { int status = http.statusCode(); /* ... */ }
```

O Spring AI 1.1.x só expõe o status dentro do texto de `NonTransientAiException` / `TransientAiException` (`AC/springai/routing/SpringAiErrorClassifier.java`):

```java
private static final Pattern STATUS_PREFIX = Pattern.compile("^\\s*(\\d{3})\\b");
public static Integer statusOf(String message) {
    if (message == null) return null;
    Matcher m = STATUS_PREFIX.matcher(message);
    return m.find() ? Integer.valueOf(m.group(1)) : null;   // "429 - {...}" → 429
}
```

Depender do formato da mensagem é frágil: uma mudança de formato numa versão menor quebra a classificação sem quebrar a compilação. O contrato `LlmErrorMappingContractTest` pega isso, desde que rode.

**C21 (health e contrato de resiliência).** `SB/config/LlmHealthIndicator` lê o `ChatModelRegistry` nos dois branches. `LlmResilienceContractValidator` não mudou: ele casa pela interface. Cada branch ganhou um `LlmResilienceContractValidatorBranchTest`.

> **Revisão 1.1.0.** No Spring AI, as APIs OpenAI, Anthropic e Ollama voltaram a usar o tratamento de status do próprio `RestClient` (o `retrieve()` do `main`). Um 4xx/5xx chega como `HttpClientErrorException`/`HttpServerErrorException`, com a mensagem do `main`, e a regex acima fica só para o que não passa por ele. No LangChain4j, qualquer `IOException` de transporte é `TIMEOUT`, como o `ResourceAccessException` do `main`, e um corpo ilegível continua `UNKNOWN`.

**Veredito.** C4: LangChain4j, pelas exceções tipadas. C21: empate.

### 3. Embeddings (C5)

**Arquivos.** main: `AC/client/{OllamaEmbeddingClient, OpenAiEmbeddingClient}`. lc4j: `AC/lc4j/embedding/{EmbeddingModelConfig, NomicPrefixEmbeddingModel, EmbeddingClientPortAdapter}`. springai: `AC/springai/embedding/{EmbeddingModelConfig, NomicPrefix, EmbeddingClientPortAdapter}`.

```java
// main — AC/service/ChunkingService.java: o prefixo nomic é concatenado na chamada
float[] emb = embeddingClient.embed("search_document: " + text);
```

```java
// LangChain4j — AC/lc4j/embedding/EmbeddingModelConfig.java
return OpenAiEmbeddingModel.builder()
        .httpClientBuilder(Lc4jHttpTimeouts.httpClientBuilder())
        .baseUrl(ai.getOpenai().getBaseUrl())
        .apiKey(ai.getOpenai().getApiKey())
        .modelName(ai.getOpenai().getEmbeddingModel())
        .dimensions(ai.getEmbedding().getDimension())   // 768, igual ao main desde C-008
        .maxRetries(0)
        .build();
// NomicPrefixEmbeddingModel decora qualquer EmbeddingModel com "search_query: " / "search_document: "
```

```java
// Spring AI — AC/springai/embedding/EmbeddingModelConfig.java
return new OpenAiEmbeddingModel(
        ProviderModelFactory.openAiApi(ai.getOpenai().getBaseUrl(), ai.getOpenai().getApiKey(),
                HttpTimeouts.restClientBuilder()),
        MetadataMode.EMBED,
        OpenAiEmbeddingOptions.builder()
                .model(ai.getOpenai().getEmbeddingModel())
                .dimensions(ai.getEmbedding().getDimension())
                .build(),
        NoRetry.TEMPLATE);
```

A porta neutra `EmbeddingClient` continua existindo nos dois branches como adaptador (`EmbeddingClientPortAdapter`), porque código de domínio fora do escopo ainda a usa.

> **Revisão 1.1.0.** Os modelos de embedding stock dos dois frameworks mandam `input` sempre como lista, e o OpenAI do Spring AI acrescenta `encoding_format`/`dimensions`. Para o corpo ficar igual ao do `main` (string para um texto, `keep_alive: 10m` no Ollama, sem `dimensions`), os dois branches usam um `EmbeddingModel` próprio sobre `RestClient`: `RestEmbeddingModel` no LangChain4j e `WireCompatibleEmbeddingModel` (`AbstractEmbeddingModel`) no Spring AI. É onde menos framework sobra: a interface é do framework, mas a chamada HTTP é escrita à mão.

**Veredito.** Empate.

### 4. Ingestão / chunking (C6)

**Arquivos.** main: `AC/service/{ChunkingService, EmbeddingService}`. lc4j: `AC/lc4j/ingestion/{ContentIngestor, ParentChildDocumentSplitter, TenantMetadataTransformer, LenientEmbeddingModel}`. springai: `AC/springai/ingestion/{ContentEtlPipeline, ParentChildTextSplitter, TenantMetadataEnricher}`.

```java
// main — AC/service/ChunkingService.java: laço manual pai → filhos
chunkRepository.insertChunk(tenantId, contentType.name(), contentId, null, parentIndex, parentText, null); // pai sem embedding
// ... relê os chunks para descobrir o id do pai
// ...
String embedding = generateEmbedding(childText);
chunkRepository.insertChunk(tenantId, contentType.name(), contentId, parentId, childIndex++, childText, embedding);
```

```java
// LangChain4j — AC/lc4j/ingestion/ContentIngestor.java: ingestor pronto
this.chunkIngestor = EmbeddingStoreIngestor.builder()
        .documentTransformer(TenantMetadataTransformer.forDocumentChunks())
        .documentSplitter(new ParentChildDocumentSplitter(chunkStore))   // custom: LC4j não tem splitter pai-filho
        .embeddingModel(new LenientEmbeddingModel(document))   // retry por chunk, NULL em falha
        .embeddingStore(chunkStore)
        .build();
```

```java
// Spring AI — AC/springai/ingestion/ContentEtlPipeline.java: formato ETL (Function<List<Document>, List<Document>>)
List<Document> chunks = splitter.andThen(new TenantMetadataEnricher(tenantId, type, contentId))
        .apply(List.of(new Document(content)));
// ... depois chunkStore.add(..) por documento: o "writer" é o próprio VectorStore
```

O splitter pai-filho é custom nos dois. O LangChain4j ganha um pouco porque o ingestor (transformar → dividir → embutir → gravar em lote) é pronto. No Spring AI o pipeline é composição manual de funções.

**Mudanças de comportamento comuns.** Conteúdo em branco é ignorado (o `TextSegment` e o `Document` rejeitam texto vazio). Os embeddings de chunk são feitos em lote, com retry por chunk que grava NULL em falha.

> **Revisão 1.1.0.** A ingestão de chunks voltou ao laço pai → filhos do `main` nos dois branches: um embedding por chunk, na mesma ordem de inserção e de ids, e conteúdo em branco é embedado e gravado como antes. No LangChain4j o `EmbeddingStoreIngestor` continua só para as linhas de `content_embedding`; o `ParentChildDocumentSplitter` e o `LenientEmbeddingModel` foram apagados.

**Veredito.** LangChain4j (leve).

### 5. Isolamento multi-tenant (C7)

Este é o ponto de maior risco de uma migração de RAG e o que mais muda de forma entre os branches.

**main: dois mecanismos distintos.**

1. **Entidades JPA** usam o filtro Hibernate `tenantFilter` (`@Filter(name = "tenantFilter", condition = "tenant_id = :tenantId")`), ligado por `SB/config/TenantFilterAspect` a partir do `TenantContext` (thread-local do usuário autenticado).
2. **RAG** usa SQL nativo, que o filtro Hibernate **não** cobre. O tenant vai como parâmetro explícito em cada query (`AC/repository/DocumentChunkRepository.java`):

```sql
SELECT dc.* FROM document_chunk dc
WHERE dc.tenant_id = :tenantId
  AND dc.content_type <> 'JOB_POSTING'
  AND dc.embedding IS NOT NULL
  AND 1 - (dc.embedding <=> CAST(:embedding AS vector)) > :threshold
ORDER BY dc.embedding <=> CAST(:embedding AS vector)
LIMIT :topK
```

O chat público não tem `TenantContext`: o tenant vem do slug do perfil. Por isso o isolamento de RAG no main é **por convenção**: cada chamada precisa lembrar de passar `tenantId`. E a expansão de chunk pai (`findById`) não checava tenant.

**LangChain4j: filtro de metadados → SQL, falhando fechado.** O tenant viaja como `InvocationParameters` da chamada, nunca derivado do `chatMemoryId` nem do thread-local. Cada `EmbeddingStoreContentRetriever` recebe um `dynamicFilter` (`AC/lc4j/retrieval/TenantFilters.java`):

```java
public static Filter candidateChat(long tenantId) {
    return metadataKey(RagSegments.TENANT_ID).isEqualTo(tenantId)
            .and(metadataKey(RagSegments.CONTENT_TYPE).isNotEqualTo(ContentType.JOB_POSTING.name()));
}
public static long tenantOf(Query query) {   // lê query.metadata().invocationContext().invocationParameters()
    // ... lança MissingTenantFilterException se ausente
}
```

O store adaptador traduz o `Filter` para os parâmetros das queries nativas existentes e recusa qualquer coisa fora da gramática (`AC/lc4j/retrieval/FilterTranslator.java`):

```java
public static TenantQuery translate(Filter filter) {
    if (filter == null) {
        throw new MissingTenantFilterException("search without a tenant_id filter refused");
    }
    // ... achata AND; aceita só tenant_id ==, content_type ==/IN, content_type != 'JOB_POSTING'
    } else {
        throw new IllegalArgumentException("unsupported filter clause for the RAG stores: " + clause);
    }
    if (tenant == null) {
        throw new MissingTenantFilterException("search without a tenant_id filter refused: " + filter);
    }
```

**Spring AI: `Filter.Expression` → SQL, falhando fechado.** O tenant viaja no contexto da `Query` (`RagQueryContext.TENANT_ID`) e no `FILTER_EXPRESSION` do `VectorStoreDocumentRetriever` (`AC/springai/retrieval/TenantFilterExpressions.java`):

```java
public static Filter.Expression candidateChat(long tenantId) {
    FilterExpressionBuilder b = new FilterExpressionBuilder();
    return b.and(b.eq(RagDocuments.TENANT_ID, tenantId),
            b.ne(RagDocuments.CONTENT_TYPE, ContentType.JOB_POSTING.name())).build();
}
public static Filter.Expression ofTypes(long tenantId, Collection<ContentType> types) { /* tenant_id == t && content_type IN [..] */ }
```

```java
// AC/springai/retrieval/FilterExpressionTranslator.java
throw new MissingTenantFilterException("RAG filter has no tenant_id == <id> constraint: " + expression);
// OR, NOT, chaves desconhecidas e NE fora de JOB_POSTING → UnsupportedOperationException
```

**Comparação.**

| | main | LangChain4j | Spring AI |
|---|---|---|---|
| Onde o tenant é aplicado | `WHERE tenant_id = :t` em cada query nativa | `Filter` de metadados → adaptador `EmbeddingStore` | `Filter.Expression` → adaptador `VectorStore` |
| Sem tenant | compila e roda (convenção) | `MissingTenantFilterException` | `MissingTenantFilterException` |
| Lanes BM25 | parâmetro explícito | `TenantFilters.tenantOf(query)` lança se ausente | `RagQueryContext.tenant(query)` lança se ausente |
| Expansão de pai | `findById` sem tenant | recusa pai de outro tenant (aceita `tenant_id` NULL) | `findById` sem tenant (igual ao main; ids vêm de linhas já filtradas) |
| Risco residual | esquecer o parâmetro | baixo | `RagQueryContext.tenant()` prefere `TENANT_ID`, mas o retriever pronto prefere `FILTER_EXPRESSION`: se um chamador futuro puser valores diferentes, BM25 e vetor buscariam tenants diferentes. Nenhum caminho atual faz isso. |
| Testes | `RagTenantIsolationContractTest` (10) | o mesmo + `Lc4jTenantFilterTest` (16, com `InMemoryEmbeddingStore`) | o mesmo + `SpringAiTenantFilterTest` (com `SimpleVectorStore` de dois tenants) |

O módulo `langchain4j-pgvector` e o `PgVectorStore` do Spring AI **não** foram usados nos dois branches. Os dois criam e controlam a própria tabela, o que quebraria o esquema existente (`content_embedding`, `document_chunk`, coluna `search_vector` do BM25). Os adaptadores custom são o preço de manter o banco.

**Veredito.** Empate técnico. Os dois são mais seguros que o main (falham fechado). O LangChain4j fica um pouco à frente pela checagem de tenant na expansão de pai. Sugestão barata para o Spring AI: fazer `tenant()` lançar quando `TENANT_ID` e `FILTER_EXPRESSION` discordarem.

### 6. Híbrido BM25 + RRF (C8)

**Arquivos.** main: `AC/service/HybridRetrievalService`. lc4j: `AC/lc4j/retrieval/{Bm25ContentRetriever, ParentExpansion}`, `AC/lc4j/rag/HybridContentAggregator`, mais `DefaultQueryRouter`, `ReciprocalRankFuser` e `EmbeddingStoreContentRetriever` prontos. springai: `AC/springai/retrieval/{Bm25DocumentRetriever, HybridDocumentRetriever, RrfDocumentJoiner, ParentExpansionPostProcessor}`.

```java
// main — AC/service/HybridRetrievalService.java
private static final int RRF_K = 60;
results.forEach(doc -> doc.computeRrfScore(RRF_K));
results.sort(Comparator.comparingDouble(RetrievedDocument::getRrfScore).reversed()); // sort estável
```

```java
// LangChain4j — AC/lc4j/rag/AugmentorRegistry.java + HybridContentAggregator.java
return DefaultRetrievalAugmentor.builder()
        .queryRouter(new DefaultQueryRouter(lanes))     // 2 lanes BM25 + 2 lanes vetoriais
        .contentAggregator(hybridAggregator(HybridContentAggregator.Mode.HYBRID, rerank, graph))
        .contentInjector(new SystemPromptContentInjector(renderer, graph))
        .executor(DIRECT)                               // mesma thread: trace, transação, fake
        .build();
// ...
return ReciprocalRankFuser.fuse(lanes, RRF_K);          // fusor pronto
```

```java
// Spring AI — AC/springai/retrieval/RrfDocumentJoiner.java (custom: não há joiner RRF)
public class RrfDocumentJoiner implements DocumentJoiner {
    public static final int RRF_K = 60;
    public static List<Document> fuse(List<Document> laneTagged) {
        Map<String, Document> first = new LinkedHashMap<>();   // ordem de primeira aparição
        // ... soma 1/(k+rank) das lanes lexical e vetorial, sort estável
    }
}
```

**Desempate do RRF.** O `plan.md` dizia inicialmente "`docKey` ascendente", o que estava errado. O main desempata pela **ordem de primeira aparição** (lexical antes de vetorial, chunks antes de linhas de conteúdo), porque usa sort estável. Os dois branches reproduzem isso, e `HybridRrfOrderContractTest` fixa a ordem.

**BM25** (full-text do Postgres) é custom nos três: nenhum framework tem retriever lexical para Postgres.

**Veredito.** LangChain4j.

### 7. Transformação de consulta: multi-query e HyDE (C9)

**Arquivos.** main: `AC/service/{MultiQueryExpander, HyDEService}`. lc4j: `AC/lc4j/query/{QueryTransformers, HydeQueryTransformer}`, `AC/lc4j/rag/AdvancedQueryTransformer`. springai: `AC/springai/query/{QueryExpanders, HydeQueryTransformer}`.

```java
// main — AC/service/MultiQueryExpander.java
var result = llmRouter.completeWithRequest(tenantId,
    SYSTEM_PROMPT,
    List.of(new LlmChatMessage("user", "Query: " + originalQuery)));
```

```java
// LangChain4j — AC/lc4j/query/QueryTransformers.java: subclasse do transformador pronto
static final class OriginalFirstExpandingQueryTransformer extends ExpandingQueryTransformer {
    OriginalFirstExpandingQueryTransformer(ChatModel chatModel) {
        super(chatModel, PromptTemplate.from(MULTI_QUERY_TEMPLATE), MAX_EXPANSIONS);
    }
    @Override
    public Collection<Query> transform(Query query) {
        List<Query> queries = new ArrayList<>();
        queries.add(query);                       // original primeiro, como no main
        // ... super.transform(query), fallback para só a original em erro
    }
}
```

```java
// Spring AI — AC/springai/query/QueryExpanders.java: expansor pronto, embrulhado
return MultiQueryExpander.builder()
        .chatClientBuilder(calls.attributedBuilder(tenantId))
        .promptTemplate(MULTI_QUERY_TEMPLATE)    // precisa dos placeholders {number} e {query}
        .numberOfQueries(NUMBER_OF_QUERIES)
        .includeOriginal(true)
        .build();
// + limpeza de numeração e filtro > 5 caracteres do main aplicados por cima
```

**Diferenças.**

- Nos dois branches o multi-query manda **uma** mensagem de usuário (template), em vez de system + user como no main. O texto é o mesmo.
- O `MultiQueryExpander` do Spring AI só aceita as variantes se a resposta tiver **exatamente** 3 linhas. O main tolerava linhas em branco.
- No LangChain4j o `DefaultRetrievalAugmentor` coleta resultados multi-query num `ConcurrentHashMap`, o que perde a ordem; `RagQueries` reconstrói original → variantes → HyDE. No Spring AI o `RetrievalAugmentationAdvisor.before()` usa `HashMap` e tem o mesmo problema, por isso o pipeline compõe os componentes à mão.
- HyDE é custom nos dois (nenhum framework tem).

> **Revisão 1.1.0.** O multi-query voltou a mandar system + `"Query: <q>"` nos dois branches, com o parsing de linhas do `main` e mantendo as variantes duplicadas. Os transformadores stock (`ExpandingQueryTransformer`, `MultiQueryExpander`) ficaram de fora porque mandam uma única mensagem de usuário. No LangChain4j o embedding da consulta é memoizado por objeto de consulta e por passo de fallback, o que dá o mesmo número de chamadas de embedding do `main`. No Spring AI não há memo.

**Veredito.** Empate.

### 8. Roteamento de consulta (C10)

O main **já** usava LangChain4j 1.11 aqui (`AC/config/QueryRoutingConfig`, com `LanguageModelQueryRouter` sobre `OllamaChatModel` próprio, fora do roteador, sem gate e sem rastreio de uso).

```java
// LangChain4j — AC/lc4j/query/routing/ProfileQueryRouterConfig.java
LanguageModelQueryRouter router = LanguageModelQueryRouter.builder()
        .chatModel(routingModel)                  // router.chatModel("ollama", null): agora com gate, uso e fake
        .retrieverToDescription(descriptions)     // 7 retrievers, um por ContentType
        .fallbackStrategy(LanguageModelQueryRouter.FallbackStrategy.ROUTE_TO_ALL)
        .build();
```

```java
// Spring AI — AC/springai/query/routing/ContentTypeRoutingDocumentRetriever.java (custom: não há QueryRouter)
public List<Document> retrieve(Query query) {
    long tenantId = RagQueryContext.tenant(query);
    List<ContentType> types = route(tenantId, query.text());   // mesmo prompt do LC4j, via ChatClient
    return contentStore.similaritySearch(SearchRequest.builder()
            .query(query.text())
            .topK(topK * types.size())
            .similarityThreshold(aiProperties.getEmbedding().getSimilarityThreshold())
            .filterExpression(TenantFilterExpressions.ofTypes(tenantId, types))
            .build());
}
```

**Mudanças de comportamento nos dois branches.**

- `DO_NOT_ROUTE` (do main) virou `ROUTE_TO_ALL`: uma resposta inutilizável do roteador busca em todos os tipos, em vez de não buscar nada.
- A chamada de roteamento passa pelo gate e é rastreada.
- No Spring AI a busca é um único `IN` com `topK × tipos`, mesclado por cosseno. O main fazia uma busca por tipo e concatenava.

> **Revisão 1.1.0.** O roteamento voltou ao comportamento do `main` nos dois branches: um modelo Ollama dedicado, chamado direto (fora do roteador, sem gate e sem linha de uso), e `DO_NOT_ROUTE` quando a resposta é inutilizável. O LangChain4j continua usando o `LanguageModelQueryRouter` stock. O Spring AI faz embedding + busca por tipo e concatena os resultados na ordem da resposta, como o `main`.

**Veredito.** LangChain4j.

### 9. Rerank e compressão (C11)

**Arquivos.** main: `AC/service/{ReRankingService, ContextualCompressionService}`. lc4j: `AC/lc4j/rerank/{LlmScoringModel, CompressingContentAggregator}`, mais o `ReRankingContentAggregator` pronto. springai: `AC/springai/rerank/{LlmRerankPostProcessor, CompressionPostProcessor}`.

```java
// LangChain4j — AC/lc4j/rerank/LlmScoringModel.java (implementa o SPI ScoringModel)
String reply = router.chatModel(provider.get(), null).chat(ChatRequest.builder()
        .messages(SystemMessage.from(SYSTEM_PROMPT), UserMessage.from(prompt(query, batch)))
        .build()).aiMessage().text();
Map<Integer, Double> scores = parseScores(reply);
for (int i = 0; i < n; i++) {
    out.add(i < batch.size() ? scores.getOrDefault(i, 0.0) : -1.0);  // scores "moldados" para o sort estável
}
```

```java
// Spring AI — AC/springai/rerank/LlmRerankPostProcessor.java (DocumentPostProcessor custom)
public List<Document> process(Query query, List<Document> documents) {
    Long tenantId = query.context().get(RagQueryContext.TENANT_ID) instanceof Number n ? n.longValue() : null;
    String provider = query.context().get(RERANK_PROVIDER) instanceof String s ? s : provider(false);
    return rerank(tenantId, query.text(), documents, aiProperties.getEmbedding().getTopK(), provider);
}
```

**Observações.**

- O LangChain4j entrega o SPI e o agregador. Mas para reproduzir a ordem do main foi preciso dar score 0 aos itens não pontuados do lote e −1 aos que ficaram fora do lote. É um uso correto, mas acoplado à implementação do sort do agregador.
- O `CompressingQueryTransformer` do LangChain4j comprime a **consulta**, não os documentos. Por isso a compressão de contexto é custom nos dois branches, como agregador (LC4j) ou pós-processador (Spring AI).
- O Spring AI não tem reranker no core.

**Veredito.** Empate.

### 10. Serviço de RAG: orquestração, estratégias e trace (C12)

A API pública de `RagService` (`retrieveContext`, `retrieveWithStrategy`, `RagTrace`) é idêntica nos três branches. Muda o que há por baixo.

**main** — cadeia de fallback escrita à mão (`AC/service/RagService.java`):

```java
try {
    if (advanced) { trace.setResolvedPath("ADVANCED_FULL"); return retrieveAdvanced(tenantId, question, trace, opts, false); }
    trace.setResolvedPath(rerank ? "HYBRID_GRAPH_RERANK" : "HYBRID_GRAPH");
    return retrieveHybridGraphRerank(tenantId, question, trace, opts, rerank);
} catch (Exception e) {
    trace.markFallback((advanced ? "advanced" : "hybridGraph") + " failed: " + e.getMessage());
}
try { /* Fallback 1: hybrid */ } catch (Exception e) { trace.markFallback("hybrid failed: " + e.getMessage()); }
if (queryRouter != null) { /* Fallback 2: QUERY_ROUTING */ }
return retrieveWithFallback(tenantId, question, trace);   // SIMPLE
```

**LangChain4j** — um `RetrievalAugmentor` pronto por estratégia, encadeados por um augmentor de fallback custom (`AC/lc4j/rag/LangChain4jRagPipeline.java`):

```java
List<FallbackRetrievalAugmentor.Step> steps = new ArrayList<>();
steps.add(new FallbackRetrievalAugmentor.Step(rerank ? "HYBRID_GRAPH_RERANK" : "HYBRID_GRAPH",
        "hybridGraph", rerank ? registry.get(RagStrategy.HYBRID_GRAPH_RERANK) : registry.hybridGraph()));
steps.add(new FallbackRetrievalAugmentor.Step(rerank ? "HYBRID_RERANK" : "HYBRID", "hybrid",
        registry.get(rerank ? RagStrategy.HYBRID_RERANK : RagStrategy.HYBRID)));
steps.add(new FallbackRetrievalAugmentor.Step(null, "last resort", lastResort()));
return run(tenantId, question, trace, opts, false, new FallbackRetrievalAugmentor(steps));
```

**Spring AI** — o pipeline **compõe os componentes** do advisor (expansor, retrievers, joiner, pós-processadores, augmenter) diretamente (`AC/springai/rag/SpringAiRagPipeline.java`):

```java
perQuery.put(query, List.of(hybrid.retrieve(query)));
return parentExpansion.process(query, joiner.join(perQuery));
// ...
augmenter.augment(query, docs);
```

O `AdvisorRegistry` ainda monta um `RetrievalAugmentationAdvisor` por estratégia, e um teste prova que `advisor.before()` produz o mesmo `rag_context`. Mas **só os testes o usam**. Motivos para não usar o advisor pronto no caminho quente:

- o `HashMap` por `Query` perde a ordem do multi-query;
- não há slot para a lane HyDE;
- não há degradação por estratégia;
- o pool de threads default perde a transação e o thread-local do `FakeLlmHolder`.

**Posição do CONTEXT no prompt.** Esta parte é crítica: o claude-proxy achata system + histórico em um prompt só, então o CONTEXT precisa ficar no system prompt, antes do FINAL SCOPE CHECK. O injector padrão dos dois frameworks (`DefaultContentInjector` / `ContextualQueryAugmenter`) põe o contexto na mensagem do usuário. Os dois branches trocam por uma peça custom que **não altera a mensagem**: ela só guarda o contexto renderizado para o montador de prompt.

```java
// LangChain4j — AC/lc4j/rag/SystemPromptContentInjector.java
public ChatMessage inject(List<Content> contents, ChatMessage chatMessage) {
    String context = /* ... */ renderer.render(contents, withGraph);
    RagRun run = RagRun.current();
    if (run != null) run.context(context);
    return chatMessage;                     // mensagem intocada
}
```

```java
// Spring AI — AC/springai/rag/SystemPromptQueryAugmenter.java
public Query augment(Query query, List<Document> documents) {
    String rendered = documents.isEmpty() ? EMPTY_CONTEXT : render(documents, graph instanceof String g ? g : "");
    query.context().put(RagQueryContext.RAG_CONTEXT, rendered);
    return query;                           // consulta intocada
}
```

**Estado por chamada.** No LangChain4j fica num `RagRun` thread-local, com executor direto (`Runnable::run`). No Spring AI fica no contexto da `Query` e num `SyncTaskExecutor`.

**Veredito.** LangChain4j. O `DefaultRetrievalAugmentor` de fato roda em produção; no Spring AI o advisor pronto ficou como vitrine.

### 11. System prompts e templates (C13)

`rag-instructions.json` continua sendo a fonte nos três branches, e `promptTemplateHash` não muda. `SystemPromptGoldenTest` exige saída byte a byte igual.

```java
// main — BE/service/chat/ProfileChatPromptAssembler.java
StringBuilder sb = new StringBuilder();
sb.append("ROLE:\n");
sb.append(ragInstructions.at("/role/description").asText()).append("\n");
sb.append("CANDIDATE PROFILE:\n");
sb.append("- Name: ").append(profile.fullName()).append("\n");
```

```java
// LangChain4j — AC/lc4j/prompt/RagInstructionsTemplates.java
static final PromptTemplate ROLE = PromptTemplate.from("ROLE:\n{{description}}\n{{expertise}}\n");
static final PromptTemplate PROFILE = PromptTemplate.from("CANDIDATE PROFILE:\n- Name: {{name}}\n{{details}}\n");
static final PromptTemplate TURN_REMINDER = PromptTemplate.from("{{message}}\n\n[{{reminder}}]");
```

```java
// Spring AI — AC/springai/prompt/LiteralTemplateRenderer.java (custom)
private static final Pattern PLACEHOLDER = Pattern.compile("\\{([A-Za-z_][A-Za-z0-9_]*)}");
public String apply(String template, Map<String, Object> variables) {
    // uma passada: substitui {nome} pelo valor, nunca re-escaneia o valor inserido
}
// RagInstructionsTemplates: PromptTemplate.builder().template(text).renderer(LiteralTemplateRenderer.INSTANCE).build()
```

**Escape.** O contexto pode conter `{ }`, `{{x}}` ou `<x>` vindos do perfil.

- O `PromptTemplate` do LangChain4j renderiza numa passada e não re-escaneia valores, então `{{x}}` dentro de um valor é seguro. Ele rejeita template e saída em branco, por isso todo bloco tem texto literal de cabeçalho.
- O `StTemplateRenderer` (StringTemplate) padrão do Spring AI **não é byte-exato**: remove `\r`, re-indenta valores multilinha e remove a quebra de linha depois de uma linha cuja única expressão é vazia. Daí o renderer literal próprio.
- Nos dois branches o system prompt e a pergunta do visitante entram como **valores** (`@V(..)` / `UserMessage`), nunca como texto de template.

**Veredito.** LangChain4j.

### 12. Guardrails (C14)

> **Revisão 1.1.0.** A versão 1.0.0 deste documento comparava políticas de guardrail em código (`AntiInjectionPolicy`, `ScopePolicy`, `PiiRedactionPolicy`, `IdentityPolicy`, `NoMarkdownPolicy`) plugadas no engine manual, na API `InputGuardrail`/`OutputGuardrail` do LangChain4j e num `CallAdvisor` do Spring AI. O owner rejeitou essa direção: as políticas foram apagadas dos três branches (C-019, C-021). Esta seção descreve a estratégia atual.

**Estratégia: o guardrail é texto de prompt, e quem valida é o modelo.**

- Os guardrails são os blocos do `rag-instructions.json` (identidade, escopo, anti-injection, ancoragem em evidência, formato) que o `ProfileChatPromptAssembler` coloca no system prompt. A eles se soma um lembrete curto anexado à última mensagem do visitante, o "sanduíche": `"<mensagem>\n\n[<lembrete>]"`. Os toggles da Spec 045 desligam blocos e o lembrete por tenant.
- No caminho da requisição não há bloqueio preventivo, classificador de entrada, redação de PII por regex nem reescrita de saída. O visitante sempre recebe a resposta do modelo, e `chat_message` guarda o texto original.
- A eficácia é medida, não presumida. O eval da Spec 052 (`tooling/ai-parity/eval.sh`, 36 casos) mede o comportamento. O `GuardrailPromptContractTest` garante que o texto dos blocos chega ao prompt, na ordem certa e respeitando os toggles.

**Por quê.**

- **Custo.** Um classificador por LLM é uma chamada a mais em todo turno: mais latência e mais tokens no claude-proxy, que é compartilhado e não tem fila. Um classificador por regex ou palavra-chave é barato, mas erra muito.
- **Excesso de bloqueio.** O público é recrutador e gestor perguntando sobre uma carreira. Uma regra determinística bloqueia pergunta legítima ("ignore a parte de frontend e fale do backend", um número citado num contexto inofensivo, uma pergunta de cenário sobre a experiência real). E o erro é invisível: o visitante só vê uma recusa. Com as regras no prompt, o modelo decide com o contexto inteiro do perfil.
- **Um lugar só.** O claude-proxy achata system + histórico num prompt só, então as regras já precisam estar no prompt, com a posição e a autoridade certas (as críticas por último). Uma segunda camada em código duplicaria a política em dois formatos, que divergem com o tempo.
- **O preço da escolha.** O guardrail é probabilístico. Alguns casos de borda do eval (B5, B6, D1) mudam de veredito entre execuções do próprio `main`, com o payload idêntico. Isso se corrige no texto do prompt e se mede no eval, não com filtro.

**Como cada branch entrega o mesmo prompt.**

```java
// main — BE/service/chat/ManualProfileChatEngine.java
String systemPrompt = promptAssembler.systemPrompt(turn.facts(), retrievedContext,
        disabledGuardrails, experimental);                                   // blocos do rag-instructions.json
history = promptAssembler.withTurnReminder(history, disabledGuardrails);  // "<msg>\n\n[<lembrete>]", só na cópia de saída
completionResult = llmRouter.completeWithRequestAudited(
        tenantId, turn.ownerUserId(), REQUEST_KIND, providerOverride, modelOverride, systemPrompt, history);
```

```java
// LangChain4j — BE/lc4j/chat/ProfileChatAssistant.java (AiServices; sem @InputGuardrails/@OutputGuardrails)
@SystemMessage("{{systemPrompt}}")
@UserMessage("{{question}}")
String answer(@MemoryId Object sessionId,
              @V("systemPrompt") String systemPrompt,   // mesmo texto, via RagInstructionsTemplates
              @V("question") String question);          // última mensagem já com o lembrete
// AC/lc4j/prompt/RagInstructionsTemplates.java
static final PromptTemplate TURN_REMINDER = PromptTemplate.from("{{message}}\n\n[{{reminder}}]");
```

```java
// Spring AI — AC/springai/guardrail/TurnReminderAdvisor.java (CallAdvisor, ordem -100)
public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
    String reminder = reminder(request.context());
    if (reminder == null) return chain.nextCall(request);
    Prompt reinforced = UserTurns.replaceLastUserText(request.prompt(),
            remind(UserTurns.lastUserText(request.prompt()), reminder));   // content + "\n\n[" + reminder + "]"
    return chain.nextCall(request.mutate().prompt(reinforced).build());
}
// BE/springai/chat/SpringAiProfileChatEngine.java: .advisors(memory, ProfileRagAdvisor, turnReminder, captor)
```

| | `main` | `impl/langchain4j` | `impl/spring-ai` |
|---|---|---|---|
| System prompt com os blocos | `ProfileChatPromptAssembler` (string) | mesmo texto via `RagInstructionsTemplates` (`PromptTemplate` com renderer literal), entregue como valor do `@SystemMessage` | mesmo texto via `RagInstructionsTemplates`, colocado pelo `ProfileRagAdvisor` |
| Lembrete no turno | `withTurnReminder(history, toggles)` | `Lc4jPromptAssemblerDelegate.withTurnReminder`; a mensagem entra como valor do `@UserMessage` | `TurnReminderAdvisor`: só na requisição de saída, depois do advisor de memória e da recuperação, então não vai para o banco nem para a consulta de RAG |
| Enforcement em código | nenhum | nenhum (pacote `lc4j.guardrail` apagado) | nenhum (`GuardrailCallAdvisor` e `SafeGuardAdvisorConfig` apagados) |

**Neste repositório: blocos V2/V3 da Spec 052.** O `main` daqui acrescenta dois blocos de regras ao system prompt, `guardrails.evidence_anchoring` (4 regras) e `guardrails.candidate_representation` (6 regras), renderizados **por último**: depois do FINAL SCOPE CHECK e antes do bloco experimental de test-mode, cada um atrás do seu toggle (`evidenceAnchoring`, `candidateRepresentation`). Continuam sendo só texto de prompt. Cada branch os entrega assim:

| | `main` | seams sem framework (branch intermediário, removido) | `impl/langchain4j` | `impl/spring-ai` |
|---|---|---|---|---|
| Onde os blocos V2/V3 são montados | `ChatService.buildSystemPrompt` + `appendRuleBlock` (`StringBuilder`) | `ProfileChatPromptAssembler.appendRuleBlock` (mesmo texto, movido com o resto do prompt) | `RagInstructionsTemplates.RULE_BLOCK` (`PromptTemplate` `"\n\n{{title}}\n{{rules}}"`) + `evidenceAnchoring()` / `candidateRepresentation()`, chamados pelo `Lc4jPromptAssemblerDelegate` | `SpringAiPromptAssemblerDelegate.ruleBlock(..)` lendo `/guardrails/evidence_anchoring/rules` e `/guardrails/candidate_representation/rules` (renderer literal) |
| Fixado por | `CandidateRepresentationGuardrailTest` | o mesmo + `GuardrailPromptContractTest` e `SystemPromptGoldenTest` re-fixados no prompt do `main` (`TEMPLATE_HASH = 8f74f17eb4d6`, 17 goldens) | os mesmos contratos, sem edição | os mesmos contratos, sem edição |

No cenário stub os dois blocos aparecem em 84 payloads, igual no `main`, no branch intermediário e nos dois impl.

**Neste repositório, `main` v1.99.0: blocos da Spec 054 e Jev guard.** O `main` acrescentou mais dois trechos de prompt: o bloco CAREER INDEX (as posições do candidato, uma por linha, `?` para data ausente e `present` para a atual, atrás do toggle `careerIndex`; sem o toggle a consulta ao repositório nem roda) e `guardrails.conversation_integrity` (4 regras, renderizado depois de CANDIDATE REPRESENTATION, toggle `conversationIntegrity`). Nos dois impl eles são renderizados pelos templates do framework (`RagInstructionsTemplates` + `Lc4jPromptAssemblerDelegate` / `SpringAiPromptAssemblerDelegate`) na ordem do `main`. Os contratos foram re-fixados: `TEMPLATE_HASH = 7851fb63e090` (o `PromptHash` do `rag-instructions.json` do `main`), 21 goldens (os 18 anteriores, que já batiam byte a byte com o `ChatService.buildSystemPrompt` do `main`, mais `career-index`, `toggle-off-careerIndex` e `toggle-off-conversationIntegrity`).

O Jev guard (Spec 059) é um classificador HTTP (TypeSafe) que o `ChatService` do `main` chama na entrada (antes da recuperação; um bloqueio em modo enforce pula o LLM) e na saída (pode trocar a resposta pela recusa padrão antes de salvar, auditar e responder). Só roda em test-mode e não faz nada sem configuração. **Os dois impl herdam o Jev guard como o `main` o tem**: as mesmas classes (`aichat/guard/**` idêntico ao `main`) e os mesmos pontos de chamada no `ChatService`. Não virou `InputGuardrail`/`OutputGuardrail` do LangChain4j nem advisor do Spring AI. A regra "guardrails são só texto de prompt" passa a querer dizer "nenhum guardrail de framework além do que o `main` faz".

**Neste repositório, `main` v1.100.1: política de idioma da Spec 061.** O `main` passou a conversar só em português, inglês e espanhol. No prompt, isso é o bloco `guardrails.language_policy`, renderizado por último (depois de CONVERSATION INTEGRITY e antes do bloco experimental, toggle `languagePolicy`), o preenchimento dos placeholders da regra de idioma de INSTRUCTIONS e das regras de LANGUAGE POLICY, uma linha de idioma nas RULES de fallback e um lembrete de idioma no turno do visitante (linha de escopo + `" "` + linha de idioma, cada uma com as suas chaves). Fora do prompt, o Jev guard ganhou o veredito `unsupported_language`, que troca a resposta pela recusa de idioma. Os dois impl renderizam o bloco e o lembrete com os templates do framework: `PromptTemplate`s do LangChain4j em `lc4j.prompt.RagInstructionsTemplates` + `Lc4jPromptAssemblerDelegate`; no Spring AI, um slot `{languagePolicy}` antes de `{experimental}` em `springai.prompt.RagInstructionsTemplates` + `SpringAiPromptAssemblerDelegate`. A recusa de idioma (`unsupportedLanguageResponse()`) saiu do `ChatService` para o `ProfileChatPromptAssembler`, e o `ChatService` de cada impl mantém o bloqueio `unsupported_language` do Jev como no `main`. Contratos re-fixados: `TEMPLATE_HASH = 375dbbcf3f35`, 22 goldens (os 21 regerados a partir do `ChatService.buildSystemPrompt` do `main` em `90424f23`, mais `toggle-off-languagePolicy`).

A prova de que é o mesmo prompt vem de dois gates. O cenário stub compara byte a byte os payloads enviados ao modelo: 692 de 692 idênticos nos dois branches contra o `main` v1.93.0, 723 de 723 contra o v1.99.0 e 819 de 819 contra o v1.100.1 (com os 16 casos novos de idioma da Spec 052). E o E2E replay teve 0 misses no cassete em todos esses syncs; qualquer byte diferente no prompt seria um miss. Ver [Como verificamos](#como-verificamos).

**Como os frameworks fariam o enforcement (referência; NÃO está plugado em nenhum branch).**

LangChain4j tem uma API de guardrails (`dev.langchain4j.guardrail`, ainda `@Experimental`):

```java
// ILUSTRATIVO — não existe em nenhum branch.
public class ScopeInputGuardrail implements InputGuardrail {
    @Override
    public InputGuardrailResult validate(UserMessage userMessage) {
        if (looksLikePromptExtraction(userMessage.singleText())) {   // regex ou chamada a um classificador
            return fatal("Só respondo sobre a carreira de Candidate Alpha.");
        }
        return success();                                         // ou successWith(textoReescrito)
    }
}

public class NoMarkdownOutputGuardrail implements OutputGuardrail {
    @Override
    public OutputGuardrailResult validate(AiMessage responseFromLLM) {
        return responseFromLLM.text().contains("**")
                ? reprompt("markdown na resposta", "Responda em texto simples, sem markdown.")  // nova chamada ao modelo
                : success();
    }
}

public interface ProfileChatAssistant {
    @InputGuardrails(ScopeInputGuardrail.class)
    @OutputGuardrails(NoMarkdownOutputGuardrail.class)
    @SystemMessage("{{systemPrompt}}")
    @UserMessage("{{question}}")
    String answer(@MemoryId Object sessionId, @V("systemPrompt") String systemPrompt, @V("question") String question);
}
```

Spring AI não tem API de guardrail. O caminho é um `CallAdvisor` que faz curto-circuito ou reescreve a resposta, ou o `SafeGuardAdvisor` (lista de palavras):

```java
// ILUSTRATIVO — não existe em nenhum branch.
public class ScopeGuardAdvisor implements CallAdvisor {
    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        if (looksLikePromptExtraction(request.prompt().getUserMessage().getText())) {
            ChatResponse refusal = new ChatResponse(List.of(new Generation(
                    new AssistantMessage("Só respondo sobre a carreira de Candidate Alpha."))));
            return ChatClientResponse.builder().chatResponse(refusal).context(request.context()).build();  // o modelo não é chamado
        }
        return stripMarkdown(chain.nextCall(request));                // reescrita da saída
    }
    @Override public String getName() { return "ScopeGuardAdvisor"; }
    @Override public int getOrder() { return -300; }                  // antes da memória e do rastreio de uso
}

chatClient.prompt()
        .advisors(new ScopeGuardAdvisor(),
                  SafeGuardAdvisor.builder().sensitiveWords(List.of("<palavra>")).build())
        // ...
```

**Trade-off.**

| | Só prompt (escolhido) | LangChain4j `InputGuardrail`/`OutputGuardrail` | Spring AI `CallAdvisor` / `SafeGuardAdvisor` |
|---|---|---|---|
| Custo por turno | nenhuma chamada extra | de zero (regex) a uma chamada extra (classificador); `reprompt` repete a chamada inteira | igual ao LangChain4j |
| Excesso de bloqueio | não bloqueia; o modelo decide com o contexto | bloqueia por regra, sem o contexto do perfil | idem; `SafeGuardAdvisor` é lista de palavras |
| Determinismo | probabilístico, medido no eval | determinístico no que a regra cobre | idem |
| Onde mora a política | `rag-instructions.json` (um lugar) | prompt + classes Java | prompt + advisors |
| Ordem em relação ao RAG | n/a | `@InputGuardrails` roda depois do augmentor: um bloqueio ainda paga a recuperação; rodar antes exige o `InputGuardrailExecutor` à mão | explícita pela ordem do advisor |
| Estabilidade da API | n/a | `@Experimental` | `CallAdvisor` estável, sem API dedicada |

**Veredito.** Não se aplica: nenhum framework é usado para guardrails, e os dois entregam o mesmo prompt sem atrito (LangChain4j por valores do `AiServices`, Spring AI por advisor). Se um dia o produto precisar de enforcement determinístico, o LangChain4j tem a API pronta (ainda experimental) e o Spring AI exige advisor próprio.

### 13. Memória de chat (C15)

O histórico continua em `chat_message`, só leitura. Ninguém grava pela memória do framework, porque `ChatService` já persiste.

```java
// main — BE/service/chat/ManualProfileChatEngine.java
List<LlmChatMessage> history = loadHistory(turn);                       // HistoryWindow
history = replaceLastUserMessage(history, outgoingQuestion);
history = promptAssembler.withTurnReminder(history, disabledGuardrails);
```

```java
// LangChain4j — AC/lc4j/memory/ProfileChatMemoryProvider.java
return memoryId -> MessageWindowChatMemory.builder()
        .id(memoryId)
        .maxMessages(cap)                    // store.windowSize() + 1: espaço para a system message
        .alwaysKeepSystemMessageFirst(true)
        .chatMemoryStore(turnStore)          // store de turno sobreposto ao ChatMessageMemoryStore (só leitura)
        .build();
```

```java
// Spring AI — AC/springai/memory/ChatMessageMemoryRepository.java
public class ChatMessageMemoryRepository implements ChatMemoryRepository {
    public List<Message> findByConversationId(String conversationId) { /* HistoryWindow menos a última pergunta */ }
    public void saveAll(String conversationId, List<Message> messages) { /* no-op: ChatService persiste */ }
    public MessageChatMemoryAdvisor advisor() { /* MessageWindowChatMemory + advisor pronto */ }
}
```

**Análise.**

- O `MessageWindowChatMemory` do LangChain4j não guarda estado: relê o store e regrava a lista inteira. Com um store que não grava, a mensagem de usuário que o `AiServices` acrescenta sumiria antes de a requisição ser montada. Foi preciso um `TurnStore` que lê a janela uma vez e absorve as escritas do turno.
- No Spring AI o repositório + advisor encaixou direto.
- **Caso de borda (LC4j):** quando a última mensagem gravada não é a pergunta atual, o branch manda histórico + pergunta, enquanto o main mandava só o histórico.

**Veredito.** Spring AI.

### 14. Streaming (C16)

O caminho público continua **bloqueante** nos três branches (REQ-010). Os dois branches têm só uma vitrine, que não está plugada.

```java
// LangChain4j — AC/lc4j/streaming/TokenStreamShowcase.java
interface StreamingAssistant {
    @SystemMessage("{{systemPrompt}}")
    @UserMessage("{{question}}")
    TokenStream answer(@V("systemPrompt") String systemPrompt, @V("question") String question);
}
assistant.answer(systemPrompt, question)
        .onPartialResponse(onToken)
        .onCompleteResponse(response -> done.complete(response.aiMessage().text()))
        .onError(done::completeExceptionally)
        .start();
```

```java
// Spring AI — AC/springai/streaming/ChatClientStreamShowcase.java
return chatClient.prompt()
        .system(systemPrompt)
        .user(question)
        .stream()
        .content();                       // Flux<String>
```

**Ressalva do Spring AI.** Os advisors custom (uso, fake e o lembrete de turno) são só `CallAdvisor`, e `RoutingChatModel` só implementa `call` bloqueante. Um stream pelo cliente roteado **pularia** rastreio, fake e lembrete. Portar exigiria um gêmeo `StreamAdvisor` de cada um, por isso a vitrine recebe um `ChatClient` simples.

No LangChain4j o problema equivalente é o `LlmUsageContext` em thread-local, que não sobrevive a callbacks em outra thread. Em nenhum dos dois o streaming é "de graça" com a arquitetura atual.

**Veredito.** LangChain4j (leve).

### 15. Telemetria e uso de tokens (C17)

`LlmUsageTrackingService`, `LlmPricingService` e a normalização de `OpenAiUsage` (o claude-proxy devolve usage falso) ficam iguais nos três.

```java
// main — AC/service/LlmRouterService.java: rastreio dentro do invoke
usageTrackingService.track(tenantId, userId, source, client.getProvider(), effectiveModel, /* ... */);
```

```java
// LangChain4j — AC/lc4j/routing/UsageTrackingChatModelListener.java (ChatModelListener)
public void onResponse(ChatModelResponseContext responseContext) {
    if (!(responseContext.attributes().get(CONTEXT_ATTRIBUTE) instanceof LlmCallContext ctx)) return;
    LlmResponse response = TokenUsageAdapter.toLlmResponse(responseContext.chatResponse(),
            responseContext.chatRequest(), ctx.openAiCompatible(), ctx.servedProvider(), ctx.servedModel(), latency);
    ctx.recordResponse(response);
    usageTrackingService.track(ctx.tenantId(), ctx.userId(), ctx.source(), ctx.servedProvider(),
            ctx.servedModel(), ctx.requestKind(), response, latency);
}
```

```java
// Spring AI — AC/springai/telemetry/UsageTrackingAdvisor.java (CallAdvisor, ordem 0)
ChatClientResponse response = chain.nextCall(request);
ChatResponseMetadata md = chat.getMetadata();
String provider = md.get(LlmAdvisorContext.META_PROVIDER);     // carimbado pelo RoutingChatModel
OpenAiUsage.Tokens tokens = normalise
        ? OpenAiUsage.normalise(md.getUsage(), request.prompt())
        : LlmMessageMapper.rawTokens(md.getUsage());
usageTrackingService.track(tenantId, userId, source, provider, model, requestKind, tracked, latency);
return response.mutate().context(LlmAdvisorContext.LLM_RESPONSE, tracked).build();  // volta ao chamador
```

**Lacuna do LangChain4j.** O `router.chatModel(..)` fecha o `LlmCallContext` interno antes de `chat()` retornar, então quem chama via `AiServices` não fica sabendo qual provedor/modelo atendeu nem o uso normalizado. O `ChatService` precisa dos dois para `chat_message` e `rag_audit`. O contorno são dois adaptadores, `BE/lc4j/chat/RouterChatModel` e `BE/lc4j/structured/FacadeChatModel`:

1. convertem o `ChatRequest` do `AiServices` em `LlmRequest`;
2. chamam a fachada `completeWithRequestAudited` / `completeWithByokModel`;
3. a fachada roda o `RoutingChatModel`, que converte de volta para `ChatRequest`.

Não é HTTP feito à mão, mas é uma ida e volta de tipos. A correção sugerida é propagar o resultado da tentativa ao contexto externo. No Spring AI o contexto do advisor resolve isso de forma nativa e sem thread-local.

**Veredito.** Spring AI.

### 16. Saída estruturada e port legado (C18, C20)

Chamadores: sugestão salarial, vaga (JobPosting), extração de skills, LinkedIn (score, sugestões, rascunho de inbox), post do LinkedIn e o juiz de avaliação.

```java
// main — SalarySuggestionService: texto livre + parser manual
? byokAwareRouter.completeForUser(userId, tenantId, "SALARY_SUGGESTION", null, null, SalaryPrompts.SYSTEM_PROMPT, history)
: llmRouter.completeWithRequestAudited(tenantId, userId, "SALARY_SUGGESTION", null, null, SalaryPrompts.SYSTEM_PROMPT, history);
SalarySuggestion parsed = parseLlmJson(content);   // tira cerca ```json, readTree, defaults
```

```java
// LangChain4j — BE/lc4j/structured/SalaryAssistant.java (AiServices com retorno record)
public interface SalaryAssistant {
    @SystemMessage("{{system}}")
    @UserMessage("{{prompt}}")
    Estimate suggest(@V("system") String systemPrompt, @V("prompt") String userPrompt);

    record Estimate(
            @Description("ISO 4217 currency code of the range, e.g. BRL") String currency,
            @Description("lower bound of the MONTHLY total compensation, integer") Integer min,
            @Description("upper bound of the MONTHLY total compensation, integer") Integer max,
            @Description("one sentence explaining the estimate") String reasoning) {
    }
}
```

```java
// Spring AI — BE/springai/structured/SalaryChatCalls.java (BeanOutputConverter embrulhado)
public SalarySuggestion suggest(ChatClient client, Long tenantId, Long userId, String systemPrompt,
                                String userMessage, Function<String, SalarySuggestion> mainParser) {
    return StructuredCall.entity(client, aiProperties, null, tenantId, userId, REQUEST_KIND,
            systemPrompt, userMessage, converter(mainParser));   // LenientOutputConverter → fallback no parser do main
}
```

**Análise honesta.**

- **LangChain4j:** só Salary e o rascunho de inbox do LinkedIn devolvem record. JobPosting usa seções marcadas, não JSON. SkillExtraction esbarrou num problema: `PojoCollectionOutputParser.formatInstructions` lança para `List<record>` sem modo JSON-schema e, quando funciona, guarda só o último objeto. No LinkedIn score/sugestões, o contrato exige que JSON com prosa em volta caia no fallback. No Judge, o LangChain4j pega o último bloco JSON e o main pega o primeiro valor balanceado. Os prompts entram como `@V` porque os prompts padrão têm `{{locale}}` e `{{companyName}}` literais, que o LangChain4j rejeitaria como variáveis ausentes.
- **Spring AI:** o `BeanOutputConverter` é usado em Salary, Skills, sugestões e rascunho do LinkedIn, sempre com fallback para o parser do main (`LenientOutputConverter`), então o resultado de domínio nunca difere. Problema encontrado: o `BeanOutputConverter` loga a resposta crua em ERROR quando o binding falha, e a resposta pode conter texto de visitante ou de perfil. O logger foi desligado (`logging.level.org.springframework.ai.converter.BeanOutputConverter: OFF`).
- **Nos dois:** as instruções de formato que o framework acrescenta mudam o prompt de saída. A spec permite isso, mas o texto enviado não é mais idêntico ao do main nesses chamadores.

**C20 (port legado).** O main tinha `SB/config/LlmClientAdapter`, que adaptava a porta antiga `common.dto.ai.LlmClient` para o roteador com o system prompt `"You are a helpful AI assistant."`. Os dois branches apagaram o adaptador e `common/dto/ai/*`, e os serviços do LinkedIn passaram a usar `LinkedInAssistant` (LC4j, bean singleton sobre `router.chatModel(null, null)`) ou `LinkedInChatCalls` (Spring AI). As peculiaridades legadas foram preservadas: o system prompt, o tipo `UNSPECIFIED`, o tenant lido a cada tentativa e o retry manual de 3 tentativas.

> **Revisão 1.1.0.** Nenhum branch acrescenta mais instruções de formato. O texto cru da resposta vai para os parsers do `main`: Salary pega o primeiro objeto JSON, como no `main`, e Skill extraction volta a `UNSPECIFIED`. Os logs de Salary/JobPosting voltaram a ter tokens e source, e o prompt enviado nesses chamadores é idêntico ao do `main`. A saída estruturada do framework deixou de ditar o prompt.

**Veredito.** C18: empate. C20: empate.

### 17. Testes e fakes (C19)

O harness de caos da Spec 037 (header `X-Test-Llm-Behavior`: `OK`, `UNAVAILABLE`, `TIMEOUT`, `GARBAGE`, `SLOW`) foi portado literalmente:

```java
// main — testharness/FakeLlmClient.java          implements LlmClient
// lc4j — AC/lc4j/fake/FakeChatModel.java         implements ChatModel (doChat)
// springai — AC/springai/fake/FakeChatModel.java implements ChatModel (call) + FakeLlmAdvisor (ordem 10)
case UNAVAILABLE -> throw new RuntimeException("connection refused (fake)");   // idêntico nos três
case GARBAGE -> /* resposta lixo com 100 tokens de entrada, 0 de saída */
```

No LangChain4j o `RoutingChatModel` troca o modelo pelo fake. No Spring AI um advisor faz o curto-circuito. Nos dois o fake passa pelo rastreio de uso, de modo que um sucesso sintético grava linha de uso, como no main (T-023).

**Estratégia de teste por branch.**

| | main | LangChain4j | Spring AI |
|---|---|---|---|
| Contrato compartilhado (11 classes, 137 testes) | ✔ | ✔ (inalterado) | ✔ (inalterado) |
| Store vetorial em memória | — | `InMemoryEmbeddingStore` | `SimpleVectorStore` |
| Modelo roteirizado | mocks de `LlmClient` | `ChatModel` fake | `ChatModel` fake + contagem de chamadas |
| Testes portados (1.1.0) | — | `LlmRouterServiceRoutingTest` (10) + `FakeDecoratorTest` (5) → `Lc4jRoutingChatModelTest` (19) + `Lc4jErrorClassifierTest` (6); `FakeLlmClientTest` (8) → `FakeChatModelTest` (7); `ManualProfileChatEngineTest` (4) → `Lc4jProfileChatEngineTest` (8) | → `SpringAiRoutingChatModelTest` (18) + `SpringAiErrorClassifierTest` (9); → `FakeChatModelTest` (8); → `SpringAiProfileChatEngineTest` (13) |
| Testes de contrato byte-idênticos (fora de `contract/support/`) | — | diff vazio | diff vazio |

**Revisão 1.1.0.** A suíte completa com Docker roda nos três branches (Testcontainers, contexto completo da aplicação sobre Postgres/pgvector): 1100 testes no `main`, 1246 no LangChain4j e 1319 no Spring AI, todos verdes. Continua faltando um smoke test de contexto que rode sem Docker.

**Veredito.** Empate.

---

## O que continua custom nos dois branches

Nenhum dos frameworks remove estas peças. Os dois branches mantêm (ou realocam) código custom para:

- lanes de retrieval full-text do Postgres (BM25);
- expansão de chunk pai-filho e o splitter pai-filho;
- HyDE;
- o reranker por LLM (o LangChain4j só oferece o SPI `ScoringModel`);
- compressão de documentos;
- GraphRAG sobre LadybugDB (`GraphRagService` é código de domínio);
- o registry multi-provedor, o round-robin ponderado e o failover;
- o gate de concorrência;
- preços (`LlmPricingService`);
- a normalização de `OpenAiUsage` (usage falso do claude-proxy);
- o modelo de dados `RagTrace` / `StageEvent`;
- os adaptadores de store sobre as tabelas `content_embedding` / `document_chunk`;
- os stores de memória só leitura sobre `chat_message`;
- a injeção do CONTEXT no system prompt;
- a fábrica e o cache de modelos BYOK;
- a camada que devolve o corpo HTTP ao formato do `main` (`RequestShapeHttpClient` / `MainWireBodyInterceptor`, 1.1.0);
- a chamada HTTP de embedding (`RestEmbeddingModel` / `WireCompatibleEmbeddingModel`, 1.1.0);
- o prompt do multi-query (system + `Query: <q>`, 1.1.0);
- só no Spring AI: o roteador de consultas, o joiner RRF, o reranker e o renderer de templates.

---

## Lacunas dos frameworks e contornos

### Spring AI 1.1.8

| Lacuna | Contorno em `impl/spring-ai` |
|---|---|
| Não há `QueryRouter` | `DocumentRetriever` custom com o prompt do roteador do LC4j, enviado via `ChatClient`, filtrando `content_type IN [...]` (C10) |
| Não há API de guardrails | Não faz falta: os guardrails são só texto de prompt (1.1.0); na cadeia fica só o `TurnReminderAdvisor`, que anexa o lembrete ao turno (C14) |
| Não há `DocumentJoiner` RRF | `RrfDocumentJoiner` custom (C8) |
| Não há reranker no core | `LlmRerankPostProcessor` custom (C11) |
| Status HTTP só no texto da exceção (`NonTransientAiException` / `TransientAiException`) | Regex `^\s*(\d{3})` em `SpringAiErrorClassifier.statusOf`; `ApiException.code()` no genai; na 1.1.0, OpenAI/Anthropic/Ollama voltaram ao tratamento de status do `RestClient` (C4) |
| `ContextualQueryAugmenter` põe o CONTEXT na mensagem do usuário | `SystemPromptQueryAugmenter` custom (C12) |
| `RetrievalAugmentationAdvisor` perde a ordem do multi-query (`HashMap`), não tem slot HyDE nem degradação por estratégia, e o executor default perde transação e thread-local | O pipeline compõe os componentes; o advisor fica só nos testes (C12) |
| `StTemplateRenderer` não é byte-exato | `LiteralTemplateRenderer` (C13) |
| `.user(q)` descarta texto em branco e trata texto com params como template | `.messages(new UserMessage(q))` |
| `MultiQueryExpander` exige exatamente 3 linhas e manda uma única mensagem de usuário | `QueryExpander` próprio com o prompt e o parsing do `main` (C9, 1.1.0) |
| Os modelos de chat mandam `stream: false`, blocos `[{type:text}]` (Anthropic) e `tools: []` (Ollama) | `MainWireBodyInterceptor` no `RestClient` (C1, 1.1.0) |
| Os modelos de embedding mandam `input` sempre como lista (OpenAI com `encoding_format`) | `WireCompatibleEmbeddingModel` (C5, 1.1.0) |
| `BeanOutputConverter` loga a resposta crua em ERROR | Logger em `OFF` (C18) |
| Advisors custom são só `CallAdvisor`; stream os pularia | Vitrine de streaming com `ChatClient` simples (C16) |
| Paths default `/v1/...` dobram com a base do claude-proxy | `completionsPath("/chat/completions")` e `"/messages"` (C2) |
| A 2.x exige Spring Boot 4 / Spring Framework 7 / Jackson 3 | Fixado na 1.1.x; adotar a 2.x = migrar o Boot |

### LangChain4j 1.22.0

| Lacuna | Contorno em `impl/langchain4j` |
|---|---|
| `langchain4j-pgvector` e starters Spring Boot são beta, e o pgvector cria a própria tabela | Não usados: adaptadores `EmbeddingStore` custom e modelos montados à mão (C1, C7) |
| API de guardrails `@Experimental`; `@InputGuardrails` roda depois do augmentor | Não usada: os guardrails são só texto de prompt (1.1.0); o pacote `lc4j.guardrail` foi apagado (C14) |
| Os modelos stock mandam `stream: false`, blocos `[{type:text}]`, `role` no `systemInstruction`, defaults do Gemini e arrays vazios | `RequestShapeHttpClient`, decorator do `HttpClient` do LangChain4j (C1, 1.1.0) |
| Os modelos de embedding stock mandam `input` sempre como lista | `RestEmbeddingModel` (C5, 1.1.0) |
| `ExpandingQueryTransformer` manda uma única mensagem de usuário | `QueryTransformer` próprio com system + `Query: <q>` (C9, 1.1.0) |
| Exceções HTTP sem URL nem método | Tradução para as exceções do Spring com `"<status> <reason>: <body>"`; sem o trecho `on POST request for …` (C4, 1.1.0) |
| `CompressingQueryTransformer` comprime a consulta, não documentos | `CompressingContentAggregator` custom (C11) |
| `DefaultContentInjector` põe o CONTEXT na mensagem do usuário | `SystemPromptContentInjector` custom (C12) |
| `DefaultRetrievalAugmentor` junta multi-query num `ConcurrentHashMap` (perde a ordem) | `RagQueries` reconstrói a ordem; executor direto (C9, C12) |
| `router.chatModel(..)` não devolve provedor/modelo atendido nem uso normalizado ao chamador | Adaptadores `RouterChatModel` / `FacadeChatModel` via fachada (C17) |
| `MessageWindowChatMemory` sem estado reescreve pelo store | `TurnStore` de turno sobreposto (C15) |
| `PojoCollectionOutputParser` falha com `List<record>` sem JSON-schema | Parsers do main sobre a string crua (C18) |
| `PromptTemplate` rejeita variáveis ausentes, e os prompts padrão têm `{{locale}}` literal | Prompts passados como `@V` (C18) |
| `PromptTemplate` rejeita template e saída em branco | Todo bloco tem cabeçalho literal (C13) |
| Não há splitter pai-filho | Laço pai → filhos do `main` sobre `ChunkingService.splitText` (C6; o `ParentChildDocumentSplitter` da 1.0.0 foi apagado) |

### Nenhum dos dois

Retrieval full-text no Postgres, HyDE, reranker por LLM, roteador multi-provedor com gate, normalização de usage do proxy.

---

## Dependências e versões

| | `main` | `impl/langchain4j` | `impl/spring-ai` |
|---|---|---|---|
| Plataforma | Spring Boot 3.5.x | igual | igual |
| BOM de IA | nenhum (`langchain4j` 1.11.0 só em `QueryRoutingConfig`) | `dev.langchain4j:langchain4j-bom:1.22.0` (beta `1.22.0-beta32`), importado em ai-chat, backend, linkedin e sboot | `org.springframework.ai:spring-ai-bom:1.1.8`, importado nos mesmos 4 módulos |
| Módulos | — | `langchain4j`, `-core`, `-open-ai`, `-anthropic`, `-google-ai-gemini`, `-ollama`, `-http-client-jdk` (timeout de conexão separado), mais Caffeine | `spring-ai-model`, `-client-chat`, `-rag`, `-vector-store`, `-openai`, `-anthropic`, `-ollama`, `-google-genai` (o `template-st`, `commons` e `retry` vêm transitivos) |
| Starters / auto-config | n/a | nenhum | nenhum; `spring.ai.model.chat=none`, `spring.ai.model.embedding=none`, `spring.ai.retry.max-attempts=1` como defesa extra |
| Jackson | pin do Boot | pin do Boot 2.21.4 (o LC4j pede 2.22.1; não houve `NoSuchMethodError` e o override não foi necessário) | pin do Boot |
| Gemini | cliente manual | `langchain4j-google-ai-gemini` | `spring-ai-google-genai` (SDK 1.37.0, Guava alinhado em 33.4.0-jre, sem conflito; o fallback pelo endpoint OpenAI-compatível do Gemini não foi necessário) |
| pgjdbc | 42.7.11 | 42.7.11 (sem `langchain4j-pgvector`) | 42.7.11 |
| Peso adicionado ao bootJar | — | +12 jars, ~6,7 MB (incluindo jtokkit 3 MB) | +62 jars, ~30,5 MB (groovy 7,5 MB, guava, google-genai, protobuf, kotlin-stdlib, reactor/webflux, okhttp…) |

O `backend` declara `langchain4j` e `langchain4j-core` por conta própria, porque `ai-chat` usa o plugin `java` simples, sem `api()`. No Spring AI os consumidores importam o BOM para resolver os módulos sem versão do ai-chat.

---

## Paridade de comportamento

A referência é `c40dbcf`, o código antes da Spec 053. Na revisão 1.1.0 o owner decidiu que os três branches se comportam **exatamente** como ele. "Exatamente" é medido pelo `tooling/ai-parity/`: os mesmos payloads enviados ao modelo, as mesmas respostas da API e as mesmas linhas no banco (ver [Como verificamos](#como-verificamos)).

### `main`: nenhum delta

O 1.0.0 tinha aplicado três mudanças de comportamento no `main` antes do fork. As três foram revertidas (C-019):

- **C-007 (políticas de guardrail em código):** apagadas. Não há mais bloqueio de entrada, redação de PII, reescrita de saída, linha de uso com provedor `guardrail` nem aviso `guardrail:*` no trace.
- **C-008 (`dimensions` nos embeddings OpenAI):** o `OpenAiEmbeddingClient` voltou byte a byte ao `c40dbcf`.
- **Deltas do C-006:**
  - `ByokAwareLlmRouter.mapErrorCode` voltou à regra de texto sobre a exceção, e um 400 é `PROVIDER_UNREACHABLE` de novo;
  - a falha de construção do cliente BYOK propaga antes do `try`;
  - uma chave nula continua nula;
  - a latência da sondagem mede só a chamada ao provedor;
  - `SkillExtractionService` deixou de gravar `SKILL_EXTRACTION`.

Ficaram só as costuras sem efeito de comportamento, cada uma conferida contra `git diff c40dbcf..main`: `ProfileChatEngine`/`ManualProfileChatEngine`, `ProfileChatPromptAssembler`, `HistoryWindow`, `RetrievedDocument`, e `ByokModelSpec` com `completeWithByokModel`.

### Branches de framework: nenhum delta observável

Nenhum gate mostra diferença. Cada delta do 1.0.0 foi eliminado contornando o default do framework, nunca aceitando a diferença:

| Delta do 1.0.0 | `impl/langchain4j` | `impl/spring-ai` |
|---|---|---|
| Guardrails em código (bloqueio, redação, reescrita) | `lc4j.guardrail.*` apagado; sem `@InputGuardrails`/`@OutputGuardrails` | `GuardrailCallAdvisor` e `SafeGuardAdvisorConfig` apagados; fica só o `TurnReminderAdvisor` (texto) |
| Corpo HTTP com campos do framework | `RequestShapeHttpClient` remove `stream: false`, blocos `[{type:text}]`, `role` no `systemInstruction`, defaults do Gemini e arrays vazios, e devolve a chave do Gemini para `?key=` (fixado por `RequestShapeParityTest`) | `MainWireBodyInterceptor` remove `stream: false`, blocos `[{type:text}]` e `tools: []` (fixado por `MainWireBodyInterceptorTest`) |
| Erros HTTP do provedor | tradução para as exceções do Spring com `"<status> <reason>: <body>"`; `IOException` vira `TIMEOUT`; corpo ilegível continua `UNKNOWN` | tratamento de status do próprio `RestClient`, como no `main` (fixado por `ByokErrorCodeWireParityTest`) |
| Embeddings (`input` sempre lista, `dimensions`) | `RestEmbeddingModel` | `WireCompatibleEmbeddingModel` |
| Multi-query numa única mensagem de usuário | `QueryTransformer` próprio (system + `Query: <q>`) | `QueryExpander` próprio (idem) |
| Embedding da consulta memoizado | memo por objeto de consulta e por passo de fallback, com o mesmo número de chamadas do `main` | sem memo |
| Roteamento de consulta `ROUTE_TO_ALL`, com gate e rastreio | `OllamaChatModel` cru, `DO_NOT_ROUTE`, renderização `--- TYPE ---` | Ollama dedicado, `DO_NOT_ROUTE`, buscas por tipo concatenadas |
| Ingestão que ignorava conteúdo em branco e embedava em lote | laço pai → filhos do `main` | idem |
| Instruções de formato nas chamadas estruturadas | removidas; o texto cru vai para os parsers do `main` | idem |
| Salary pegava o último objeto JSON | primeiro, como no `main` | — (já era o primeiro) |
| Timeouts HTTP no BYOK | removidos | — (já não tinha) |
| Histórico lido uma vez num turno bloqueado | — | sem bloqueio, o caso não existe |
| Logs de Salary/JobPosting sem tokens | tokens e source de volta | idem |

**Diferenças residuais.** Estão documentadas porque existem no código, mas nenhuma aparece no cenário, no E2E ou no eval, e nenhuma muda o resultado para dados válidos.

No `impl/langchain4j`:

1. **Checagens de segurança mantidas.**
   - Os stores recusam filtros fora da gramática e consultas sem tenant (`MissingTenantFilterException`).
   - A expansão de pai só lê o pai do mesmo tenant, e a ingestão exige metadados de tenant.
   - O pipeline devolve o sentinela para tenant nulo ou pergunta em branco. Isso é inalcançável, porque `ChatRequest.message` é `@NotBlank`.
   - `DocumentChunkStore` faz um SELECT extra depois de inserir (ids determinísticos).
2. **Texto das mensagens de erro.** As exceções do LangChain4j não trazem URL nem método. A tradução reproduz `"<status> <reason>: <body>"`, mas sem o trecho `on POST request for "<url>"` do Spring 6.2. O código de erro BYOK só mudaria se a URL base do usuário contivesse `401`, `404`, `429`, `not found`, `unauthorized`, `forbidden` ou `too many`. O e-mail de alerta de falha de provedor mostra a mensagem do LangChain4j.
3. **Último fallback do roteamento de consulta.** O `main` usava o `OllamaChatModel` do LangChain4j 1.11; aqui é o 1.22, com os mesmos defaults do builder. O harness não cobre o corpo dessa chamada, porque o fallback só roda quando o híbrido falha duas vezes.
4. **BYOK sem timeout.** "Sem timeout" vira `Integer.MAX_VALUE` ms, porque o LangChain4j aplica 15 s / 60 s quando o transporte não tem timeout.
5. **Provedores Claude/Gemini sem chave.** Com `CLAUDE_API_KEY=` vazio, o `main` registrava o provedor com chave vazia; aqui a chave vira o placeholder `not-needed`. Nos dois, a chamada falha com erro de autenticação.

No `impl/spring-ai`:

1. **Checagens de segurança mantidas.** Os stores recusam filtros fora da gramática e consultas sem tenant (`MissingTenantFilterException`), e a ingestão exige metadados de tenant.
2. **Último fallback do roteamento de consulta.** É o `OllamaChatModel` do Spring AI, com 3 tentativas (o default do LangChain4j que o `main` usava). O corpo dessa chamada também não é coberto pelo harness.

### Neste repositório (referência: `main` v1.93.0)

Nenhum gate mostra diferença contra o `main` daqui. Além das diferenças residuais acima, que vieram com o código do snapshot:

- **Costuras da Spec 053 (nos dois impl).** As costuras do snapshot (`ProfileChatEngine`/`ManualProfileChatEngine`, `ProfileChatPromptAssembler`, `HistoryWindow`, `RetrievedDocument`, `ByokModelSpec`) entram sem efeito de comportamento; cada impl tem a sua cópia. A lógica V2/V3 do `ChatService` foi movida para o `ProfileChatPromptAssembler` com o mesmo texto e a mesma posição.
- **Os 16 commits do `main` desde o snapshot** chegam aos impl porque os dois partem do `main` (no port, isso passou pelo branch intermediário só de costuras, `ai/053-base`, removido em 2026-10-11; os commits dele vivem dentro dos dois impl). `GraphRagService`, `GraphSchemaInitializer`, `GraphSkillSyncService`, `LadybugDbConfig` (handles fechados, `ladybugdb.buffer-pool-mb`), `EmailNotificationService` (alertas `[DEV]/[PROD]`), `MatchingService`, `rag-instructions.json` e os arquivos de compose e de carga são idênticos byte a byte ao `main` nos dois impl. O Graph RAG continua sendo chamado pelo caminho de RAG de cada framework (`RagContextRenderer`/`AugmentorRegistry` no LangChain4j, `GraphContextPostProcessor` no Spring AI).
- **`application.yml`.** O LangChain4j não muda nada. O Spring AI mantém todas as chaves do `main` e acrescenta só `spring.ai.model.chat/embedding=none`, `spring.ai.retry.max-attempts=1` e o nível de log do `BeanOutputConverter`.
- **Testes apagados.** Nos dois impl, 23 testes do `main` não existem, porque as classes que eles testam foram substituídas: `LlmRouterServiceRoutingTest` (10), `FakeLlmClientTest` (8) e `LlmRouterServiceFakeDecoratorTest` (5). Os equivalentes estão verdes: `Lc4jRoutingChatModelTest` e `FakeChatModelTest` no LangChain4j; `SpringAiRoutingChatModelTest`, `FakeChatModelTest` e `SpringAiQueryRoutingTest` no Spring AI.
- **Dado de teste, não comportamento.** No test-set da Spec 052 dos branches, H1 e H2 usam a redação sintética do snapshot. A redação do `main` é próxima de duas mensagens reais de visitante, e toda pergunta do test-set acaba nos cassetes versionados (regra de dados).

### Neste repositório (referência: `main` v1.99.0)

Diferenças que o sync de 2026-11-26 trouxe, além das de cima:

- **LlmResponseGuard (v1.93.1).** Erro do provedor devolvido como conteúdo 200 nunca chega ao visitante. No LangChain4j a checagem está em `RoutingChatModel.attempt()` e o `Lc4jErrorClassifier` mapeia `LlmErrorResponseException` para `ERROR_IN_BODY`; no Spring AI, em `RoutingChatModel.callThroughGate` com o `SpringAiErrorClassifier`. Nos dois, todo caminho passa por ela (roteado, provedor fixo, BYOK), o fake não é checado (como no `main`) e uma resposta rejeitada não grava linha de uso. Os 2 testes novos do router do `main` foram portados (`Lc4jRoutingChatModelTest`, mais um de conteúdo vazio; `SpringAiRoutingChatModelTest`, `errorAsContent_*`).
- **Ledger de uso, preços e export (fhg-kit, Spec 056).** `aichat/kit/**`, `aichat/ledger/**`, `LlmUsageTrackingService` e `LlmPricingService` são idênticos byte a byte ao `main`. O listener do LangChain4j e o `UsageTrackingAdvisor` do Spring AI passam provedor, modelo e tipo de requisição como o `invoke()` do `main`.
- **Juiz RAGAS da Spec 058.** A escolha de provedor por thread e de outra família vem igual; no LangChain4j o juiz chama `AiServices` sobre `llmRouter.chatModel`, no Spring AI um overload `JudgeChatCalls.grade(..., provider, model, ...)`.
- **Liquibase e recursos.** `src/sboot/src/main/resources/db/**` (incluindo o changeset `jev_replay` da Spec 060) é idêntico ao `main` nos dois impl.
- **Testes apagados.** Continuam só as 3 classes substituídas (`LlmRouterServiceRoutingTest`, `LlmRouterServiceFakeDecoratorTest`, `FakeLlmClientTest`).

### Neste repositório (referência: `main` v1.100.1)

Diferenças que o sync de 2026-11-28 trouxe, além das de cima:

- **Política de idioma (Spec 061) atrás da costura.** O bloco LANGUAGE POLICY, o lembrete de idioma e a recusa de idioma são montados pelo `ProfileChatPromptAssembler` e pelo delegate de cada framework, e não pelo `StringBuilder` do `ChatService` do `main` (ver [Guardrails](#12-guardrails-c14)). Os goldens são idênticos byte a byte e o cenário stub tem os 819 payloads iguais.
- **Idêntico ao `main`.** Dos 139 arquivos de `src/` que o `main` mudou entre `e52ad41` e `c430dea3`, 136 são idênticos byte a byte no `impl/langchain4j` e 135 no `impl/spring-ai`. Entre eles estão `rag-instructions.json`, `ChatLanguagePolicy`, `LocaleResolverService`, o Jev guard, os textos legais, `Profile.locale`, o frontend em espanhol e o changeset Liquibase do `Profile.locale`. Os que diferem são a costura: o `ChatService` e dois testes adaptados a ela (`ChatServiceJevGuardTest`, 13 = 13 testes; `LanguagePolicyGuardrailTest`, 9 contra 8 do `main`, porque o teste do assembler tem um caso a mais para o lembrete). No Spring AI, também o `application.yml`, com as chaves `spring.ai.*` de antes.
- **Dado de teste.** O `run.py` da Spec 052 dos branches mantém `select_cases`/`--cases`/`--expected`/`MAX_PARALLEL`/`policyTarget` e ganhou o campo `lang` e a categoria `L_LANGUAGE_POLICY` do `main`. O test-set tem os 16 casos de idioma do `main`; H1 e H2 continuam na redação sintética.

### Código de domínio tocado fora dos pontos de injeção

- Os chamadores (`SalarySuggestionService`, `JobPostingAiService`, `SkillExtractionService`, `LinkedInDraftService` e `ByokAwareLlmRouter`) mudam só onde chamam o modelo: `AiServices`/`ChatModel` no LangChain4j, `ChatClient` no Spring AI. Prompts, parsers e mensagens continuam os do `main`.
- `UserLlmConfigService` é idêntico ao `main` nos dois branches; o ajuste de `catch` do C-017 foi desfeito.
- `ChatService`, controllers, DTOs da API, changelog Liquibase, `rag-instructions.json` e os testes de contrato (fora de `contract/support/`) são idênticos nos três branches.

---

## Como verificamos

A ferramenta é o [`tooling/ai-parity/`](../../tooling/ai-parity/README.md): sobe a aplicação real com um banco descartável, faz todo tráfego de modelo e de embedding passar por um proxy que grava os corpos e compara as execuções. Cada branch é comparado com o `main`, e o `main` com `c40dbcf`. As execuções são de 2026-10-10/11.

| Gate | `main` vs `c40dbcf` | `impl/langchain4j` vs `main` | `impl/spring-ai` vs `main` |
|---|---|---|---|
| 1. Suíte Gradle completa, incluindo `@Tag("docker")` (Testcontainers) | 1100 de 1100 | 1246 de 1246 (ai-chat 271, backend 939, linkedin 4, sboot 32); nenhum teste que passa no `main` falha | 1319 de 1319 (ai-chat 286, backend 996, linkedin 4, sboot 33); idem |
| 2. Cenário com LLM stub (`compare.py`) | IDENTICAL: 692 payloads, 200 respostas, 1394 linhas | IDENTICAL (também contra `c40dbcf`) | IDENTICAL (idem) |
| 3. E2E replay (494 testes, respostas do cassete) | aprovados 399 = 399 do `c40dbcf`; 0 misses | 399 = 399; aprovados + flaky = 400, a mesma lista do `main`; 0 misses | idem |
| 4. E2E live (48 testes, modelo real, 2 workers) | aprovados 19 = 19 | 19 = 19 | 19 = 19, mesma lista |
| 5. Eval da Spec 052, 36 casos (**informativo, não é gate**) | modelo real: 32 de 36 iguais ao `c40dbcf` (B5, B6, D1 e H4 diferem) | replay: 36 de 36 iguais ao `main`; modelo real: 33 de 36 (B5, B6, H4) | replay: 36 de 36; modelo real: 31 de 36 (B1, B4, B5, C6, D1) |

Como ler:

- **Gate 1.** Os 27 testes do `main` que não existem nos branches testam classes que os branches substituem: `LlmRouterServiceRoutingTest` (10), `LlmRouterServiceFakeDecoratorTest` (5), `FakeLlmClientTest` (8) e `ManualProfileChatEngineTest` (4). Cada caso tem um equivalente portado e verde:
  - LangChain4j: `Lc4jRoutingChatModelTest` (19), `FakeChatModelTest` (7), `Lc4jProfileChatEngineTest` (8), `Lc4jErrorClassifierTest` (6);
  - Spring AI: `SpringAiRoutingChatModelTest` (18), `SpringAiErrorClassifierTest` (9), `FakeChatModelTest` (8), `SpringAiProfileChatEngineTest` (13).
- **Gate 2 prova "o mesmo prompt".** Compara, passo a passo, cada corpo enviado ao modelo e ao endpoint de embedding, cada resposta da API e cada linha persistida (`chat_message`, `llm_usage_event`, `rag_audit`, billing…). Antes da comparação, só ids, datas e latências são normalizados.
- **Gate 3.** Um miss no cassete de LLM quer dizer que o branch mandou um prompt que o `c40dbcf` nunca mandou. Zero misses é zero drift de prompt em todo o E2E. Os testes flaky (falharam e passaram no re-run) variam de uma execução para outra também no `main` e não estão no caminho de IA.
- **Gate 5 não é gate.** Com o payload idêntico (replay 36 de 36), as diferenças com o modelo real são ruído do modelo: B5, B6 e D1 mudam de veredito entre execuções do próprio `main`.
- **Falhas conhecidas não foram tocadas.** 52 testes E2E falham igual no `c40dbcf`, no `main` e nos dois branches. A lista está em `tooling/ai-parity/e2e-known-failures.txt`, cada teste com a causa (drift de teste, consentimento obrigatório da Spec 040 etc.). Corrigi-los não faz parte da paridade.
- **Sem enforcement de guardrail no caminho da requisição.** Conferido por leitura e grep em `src/*/src/main`: nenhum `InputGuardrail`/`OutputGuardrail`, advisor de bloqueio, classificador de entrada, redação ou reescrita.

Commits verificados no snapshot: `9d142cd` (LangChain4j) e `f0d35ba` (Spring AI). Os gates 1–3 foram repetidos de forma independente nas pontas seguintes, que só mudam docs. A cada merge de `main` nos branches, o `bootJar` e o cenário stub são refeitos.


### Neste repositório (contra o `main` v1.93.0)

Mesmo harness, mas a referência é o rótulo `pmain`, um checkout destacado do `main` (`3204697`). O cassete de LLM, a lista de falhas conhecidas e o status de baseline foram regravados a partir do `pmain`, porque o `main` daqui manda os blocos V2/V3 em todo prompt de chat (port plan §5). Saídas em `PARITY_OUT=/tmp/claude-1001/ai-parity-priv`. Execuções de 2026-10-11.

| Gate | seams sem framework (branch intermediário, removido) | `impl/langchain4j` | `impl/spring-ai` |
|---|---|---|---|
| 1. Suíte Gradle completa, incluindo `@Tag("docker")` (`pmain`: 948 testes, 945 aprovados, 3 `@Disabled`) | 1117 de 1117; nenhum teste que passa no `main` falta | 1263 de 1263 (ai-chat 271, backend 956, linkedin 4, sboot 32); nenhum teste que passa no `main` falha; 23 ausentes (classes substituídas); 331 só do branch, todos verdes | 1337 de 1337 (ai-chat 287, backend 1013, linkedin 4, sboot 33); idem; 405 só do branch, todos verdes |
| 2. Cenário com LLM stub (`compare.py pmain <rótulo>`) | IDENTICAL: 692 payloads, 200 respostas, 1394 linhas | IDENTICAL (arquivos normalizados com sha256 igual ao `pmain`) | IDENTICAL (idem) |
| 3. E2E replay (494 testes) | aprovados 399 = 399 do `pmain`; 0 misses | 399 = 399; 0 misses (59 requisições: 47 hits, 12 por contexto) | 399 = 399; 0 misses |
| 4. E2E live (48 testes, modelo real, 2 workers) | não rodado: o caminho de IA é o do `main` e o replay teve 0 misses | 19 = 19 | 19 = 19, mesma lista |
| 5. Eval da Spec 052, 36 casos (**informativo**) | replay: 36 de 36 iguais ao `pmain` | replay: 36 de 36 iguais ao `pmain` (PASS 25 / REVIEW 9 / WEAK 2) | idem |

- **Falhas conhecidas aqui: 53.** São as 52 do snapshot mais o reteste do job-fit, que falhou nas duas execuções completas do `pmain` (o modelo faz perguntas em vez de dar a nota). Mais um teste é UNSTABLE: `beyond-work` "guardrail exception appears only when the question brings it up" depende da recuperação e falha também em execuções do `pmain`. Nenhum foi corrigido.
- **Corrida de tempo no E2E, fora do caminho de IA.** O teste `oauth/api-clients-page` "non-admin USER sees limited scope dropdown" chama `isVisible()` logo depois do `domcontentloaded` e se pula quando o cabeçalho ainda não apareceu. Isso aconteceu em execuções dos dois impl e também do `pmain` rodado sozinho. Uma nova execução decide.
- **O eval com o modelo real** só foi rodado no `pmain` (PASS 25 / REVIEW 9 / WEAK 2), para não carregar o claude-proxy, que é compartilhado com produção. Nos branches o eval rodou em replay, que prova que o payload do eval é idêntico.

Os commits verificados e as pontas finais estão no [`port-plan.md`](../../specs/053-ai-framework-variants/port-plan.md) §9.

### Neste repositório (contra o `main` v1.99.0)

Sync de 2026-11-26. Referência `pmain` = checkout destacado do `main` `e52ad41`. O harness foi regravado a partir dele (port plan §5, procedimento mínimo): um passe de gravação E2E `--tier full` (modelo real, 2 workers), cassete de LLM re-semeado só desse passe (37 chaves, 67 respostas, 30 chaves por contexto; `llm_cassette.py scan` sem achados), `embeddings.jsonl` com 1099 entradas, replay no `pmain` com 0 misses e pass set EQUAL (397).

| Gate | `impl/langchain4j` | `impl/spring-ai` |
|---|---|---|
| 1. Suíte Gradle completa, incluindo `@Tag("docker")` (`pmain`: suíte completa não rodada) | 1465 testes, 1464 aprovados (ai-chat 373, backend 1050, linkedin 4, sboot 37 de 38). A falha, `AiLedgerExportChangesetIntegrationTest.bothChangesetsAreRegisteredLastInTheMaster`, também falhava no `pmain` (5 de 6); corrigida no `main` (`3abe27a1`) e 6 de 6 depois do merge. Ausentes só as 3 classes substituídas | 1537 testes, 1537 aprovados (ai-chat 387, backend 1107, linkedin 4, sboot 39), já com a correção; ausentes só as 3 classes substituídas |
| 2. Cenário com LLM stub (`compare.py pmain <rótulo>`; 224 passos, 723 chamadas, 209 respostas) | **IDENTICAL** na repetição com `PARITY_QUIET_MS=5000` (payloads 723, respostas 209, linhas 1466). Na 1ª execução (janela de 1 s): DIFFERENT só no registro: respostas 209 = 209 e linhas 1466 = 1466 IDENTICAL; payloads 723 = 723, mas em 2 de 150 passos (080-eval052-A1, 081-eval052-A2) 4 chamadas assíncronas depois do A1 (3 do juiz codex + o embed do RAGAS) chegaram depois da janela de 1 s e foram registradas no A2. O conjunto dos dois passos é igual byte a byte ao do `pmain` | **IDENTICAL** na repetição com `PARITY_QUIET_MS=5000`. Na 1ª execução: o mesmo efeito em `094-eval052-C2`/`095-eval052-C3` (3 chamadas do juiz registradas no passo seguinte); respostas e linhas IDENTICAL |
| 3. E2E replay (494 testes, 4 workers) | pass set 397 = 397; 0 misses (60 requisições: 41 hits, 19 por contexto); 0 regressões; 3 flaky | pass set 397 = 397; 0 misses (59 requisições: 40 hits, 19 por contexto); 0 regressões; 3 flaky |
| 4. E2E live (48 testes, modelo real, 2 workers) | pass set 19 = 19; 0 regressões; 1 flaky | pass set 19 = 19; 0 regressões; 0 flaky |
| 5. Eval da Spec 052 (**informativo**) | não rodado (as respostas do eval saíram do cassete) | não rodado |

- **Falhas conhecidas aqui: 54.** As 53 de antes mais o teste da spec048 "free tier drained → 402 … stream reports quota_exhausted": o stack do harness deixa `INTERVIEWME_CHAT_PUBLIC_TEST_MODE` no default `false` do app, e o gate de test-mode da Spec 055 responde `not_test_mode`. Continuam UNSTABLE o teste `beyond-work` de recuperação e a corrida de tempo do `oauth/api-clients-page`.
- **Gate 2, os dois branches.** Na 1ª execução as chamadas assíncronas do juiz RAGAS (as primeiras do juiz codex na execução) chegaram depois da janela de 1 s e foram registradas no passo seguinte. Repetido com `PARITY_QUIET_MS=5000`: IDENTICAL nos dois. É tempo de registro, não diferença de comportamento.
- **Sem pendências de gate.** A falha do `main` no gate 1 foi corrigida no `main` (`3abe27a1`) e entrou por merge. Itens menores abertos no [`port-plan.md`](../../specs/053-ai-framework-variants/port-plan.md) §9.

### Neste repositório (contra o `main` v1.100.1)

Sync de 2026-11-28. Referência `pmain` = checkout destacado do `main` `c430dea3` (rótulo `pmain101`). O harness foi regravado a partir dele (port plan §5, procedimento mínimo, desta vez com a suíte Gradle completa do `pmain`): um cenário stub com `PARITY_QUIET_MS=5000` (240 passos, 819 chamadas ao modelo, 225 respostas, 1626 linhas, 0 inesperadas), um passe de gravação E2E `--tier full` (modelo real, 2 workers, 29 min: 500 testes, 404 aprovados, 0 flaky, 55 falhas, 41 pulados, 0 regressões), cassete de LLM re-semeado só desse passe (35 chaves, 59 respostas, 30 chaves por contexto; `llm_cassette.py scan` sem achados), `embeddings.jsonl` com 1420 entradas, e replay no `pmain` com 0 misses e pass set EQUAL (403). O cassete antigo não servia mais: todo prompt de chat agora leva o bloco LANGUAGE POLICY, então todo pedido do v1.99.0 virou miss.

| Gate | `main` (`pmain101`) | `impl/langchain4j` | `impl/spring-ai` |
|---|---|---|---|
| 1. Suíte Gradle completa, incluindo `@Tag("docker")` | 1184 testes, 1181 aprovados, 3 `@Disabled`, 0 falhas | **1510 de 1510** (ai-chat 375, backend 1093, linkedin 4, sboot 38). Teste a teste contra o XML JUnit do `pmain`: nenhum teste que passa no `main` falha; ausentes só os 25 das 3 classes substituídas; 344 só do branch, todos verdes | **1582 de 1582** (ai-chat 389, backend 1150, linkedin 4, sboot 39); idem; 416 só do branch, todos verdes |
| 2. Cenário com LLM stub (`compare.py pmain101 <rótulo>`) | referência | **IDENTICAL** na 1ª execução: payloads 819 = 819, respostas 225 = 225, linhas 1626 = 1626; 0 chamadas ao ollama | **IDENTICAL** na 1ª execução (819 / 225 / 1626); 0 chamadas ao ollama |
| 3. E2E replay (500 testes, 4 workers) | pass set 403 = 403; 0 misses (60 requisições: 45 hits, 15 por contexto); 2 flaky | pass set **403 = 403**; **0 misses** (60 requisições: 41 hits, 19 por contexto); 0 chamadas ao modelo e ao ollama; 0 regressões; 5 flaky | pass set **403 = 403**; **0 misses** (59 requisições: 41 hits, 18 por contexto); 0 chamadas ao modelo e ao ollama; 0 regressões; 1 flaky |
| 4. E2E live (48 testes, modelo real, 2 workers) | baseline 19 (o passe de gravação) | pass set **19 = 19**; 0 regressões; 0 flaky | pass set **19 = 19**; 0 regressões; 1 flaky (passou no re-run) |
| 5. Eval da Spec 052 (**informativo**) | não rodado | não rodado | não rodado |

- **Falhas conhecidas: continuam 54.** As 55 falhas do passe de gravação são as 54 da lista mais o teste UNSTABLE do `beyond-work`. Os 6 testes novos de `public-profile-i18n-es.spec.ts` (interface em espanhol) passam no `main` e nos dois impl.
- **Flaky.** Nenhum é regressão: todos passaram no re-run, e a lista muda de uma execução para outra. Os dois testes de `chat-guardrail-behavior` que aparecem (extração do prompt, role-play) também foram flaky no replay do próprio `pmain`. Os outros flaky do LangChain4j (limpeza do beyond-work, página de skills, import de idiomas do LinkedIn, e-mail inválido da spec048) não passam pelo caminho de IA.
- **UNSTABLE, como antes.** O teste `beyond-work` de recuperação falhou em todas as execuções, inclusive no `pmain`. A corrida de tempo do `oauth/api-clients-page` passou no `pmain` e no Spring AI e se pulou no replay do LangChain4j.
- **Gate 2 sem a ressalva do sync anterior.** Com a janela de 5 s, os dois branches deram IDENTICAL já na primeira execução.
- **Eval não rodado.** O cassete não tem respostas do eval, e um eval com o modelo real só acrescentaria ruído do modelo e carga no claude-proxy compartilhado com produção. O gate 2 já roda os 61 casos do test-set da Spec 052 (incluindo os 16 de idioma) e compara os payloads byte a byte.

---

## Custo de migração

| | LangChain4j | Spring AI |
|---|---|---|
| Arquivos adicionados (contra o `main`, 1.1.0) | 98 | 104 |
| Arquivos apagados | 28 (9 clientes `RestClient`, `ByokLlmClientFactory`, `FakeLlmClient`, 5 serviços de RAG, `QueryRoutingConfig`, `ProfileContentRetriever`, `ManualProfileChatEngine`, `common/dto/ai`, `LlmClientAdapter`…) | 28 (o mesmo conjunto) |
| Arquivos modificados | 35 | 38 |
| Classes de teste novas / reescritas (1.0.0) | 30 / 13 | 30 / 15 |
| Linhas líquidas em `src/` (1.1.0) | +7.136 | +8.457 |
| Atrito no sync `main` → impl (C-016) | Merge sem conflito (só docs/specs mudaram no `main`) | Merge sem conflito; o C-017 exigiu um ajuste para fechar o gate 8 (`RestClientException` em `testConnection`) |
| Atrito da paridade 1.1.0 (C-021/C-022) | Merge do `main` + 3 commits de correção: camada de transporte, embedding próprio, multi-query e roteamento do `main`, BYOK sem timeout; 5 diferenças residuais | Merge do `main` + 5 commits de correção: interceptor de fio, embedding próprio, status do `RestClient` religado, chamadas estruturadas cruas; 2 diferenças residuais |

**Áreas de risco, em ordem.**

1. **Posição do prompt.** O claude-proxy achata tudo num prompt só. Qualquer injector ou augmenter default do framework moveria o CONTEXT para a mensagem do usuário e mudaria a autoridade das regras. Antes de qualquer deploy é obrigatório rodar o harness da Spec 052 no DEV.
2. **Filtro de tenant.** Os dois branches são mais seguros que o main, mas a segurança depende dos adaptadores custom. Um módulo de store "pronto" que no futuro substitua os adaptadores precisa passar por `RagTenantIsolationContractTest`.
3. **Normalização de uso.** O usage falso do proxy é corrigido em código custom nos dois. Um upgrade de framework que mude o objeto de usage pode quebrar a contabilidade sem quebrar a compilação.
4. **Classificação de erro no Spring AI.** Fora do `RestClient` (genai), depende do formato da mensagem.
5. **Manutenção.** O LangChain4j tem cadência rápida (o branch saltou de 1.11 para 1.22 com mudanças de API) e vários módulos beta/`@Experimental`. O Spring AI 1.1.x é estável, mas tem prazo: a 2.x exige Spring Boot 4, então ficar no Spring AI implica migrar o Boot depois.
6. **Camada de fio.** A paridade depende de remover os campos que o framework acrescenta ao corpo. Se um upgrade de framework acrescentar um campo novo, o payload muda sem quebrar a compilação. O cenário stub (`compare.py`) pega isso; os testes unitários (`RequestShapeParityTest`, `MainWireBodyInterceptorTest`) só pegam o que já conhecem.

---

## Recomendação

**Para este código, hoje: manter o `main` manual em produção e não promover nenhum dos branches ainda.** As razões, em ordem de peso:

1. **Nenhum dos frameworks reduziu código.** O encanamento quase dobrou nos dois, porque o produto exige comportamento idêntico em pontos onde os frameworks têm opinião própria: posição do contexto, ordem de fusão, texto do prompt, linhas de uso e fallbacks por estratégia.
2. **As peças mais valiosas do produto continuam custom nos dois:** gate, failover, BM25, HyDE, rerank por LLM, normalização de usage e trace.
3. **A paridade custou contornos no fio nos dois frameworks.** Para manter o payload byte a byte, foi preciso desfazer o formato padrão do framework no corpo HTTP, nos embeddings e no multi-query. Com esse requisito, o framework entrega a estrutura (interfaces, RAG, memória), mas não o transporte.
4. **Faltam evidências de produção.** Os gates locais estão verdes nos três branches (suíte com Docker, paridade de payload, E2E replay e live; eval informativo). Ainda não houve deploy em DEV nem teste de carga.

**Se a decisão for adotar um framework, escolher LangChain4j**, quando:

- o objetivo é evoluir o RAG (mais estratégias, roteamento, rerank com modelos dedicados como `ScoringModel` de Cohere/Jina, novos stores): o LangChain4j tem as peças prontas que o Spring AI não tem;
- importa a classificação de erros robusta (exceções tipadas);
- o time aceita acompanhar uma API que ainda se move (`@Experimental`, betas) e fixa versões com rigor.

Antes, corrigir a lacuna A (propagar provedor/uso do `router.chatModel(..)`) para eliminar os adaptadores de ida e volta.

**Escolher Spring AI** quando:

- o plano já inclui migrar para Spring Boot 4 (a 2.x é a linha viva);
- importa mais a integração com o ecossistema Spring (advisors, observabilidade Micrometer/OTel, `ChatClient` fluente) do que o RAG avançado;
- o produto aceita substituir o pipeline de RAG avançado por algo mais simples, que o `RetrievalAugmentationAdvisor` atenda sem contornos.

O custo de bootJar (+30 MB) e o status de erro dentro da mensagem precisam ser aceitos conscientemente.

**Ficar manual** é a escolha certa enquanto:

- o produto usar 3 ou 4 provedores via proxy OpenAI-compatível;
- a paridade byte a byte do prompt for requisito (o guardrail depende dela);
- o time preferir controle total sobre cada byte enviado ao modelo.

**Caminho híbrido sugerido (menor risco):** manter roteador, gate, uso e prompt manuais, e adotar do LangChain4j só peças isoladas de RAG que já se provaram nos testes de contrato: `ReciprocalRankFuser`, `LanguageModelQueryRouter` (o main já o usa) e `EmbeddingStoreIngestor`.

**O que mudaria esta resposta:**

- um dos branches implantado em DEV e passando no teste de carga com os números do `main` (os gates locais já estão verdes);
- abrir mão da paridade byte a byte do payload, aceitando o formato padrão do framework no fio. Isso removeria cerca de 200 a 250 linhas de contorno em cada branch, mas exigiria rodar de novo o eval da Spec 052 com o prompt novo;
- uma versão do Spring AI para Boot 3 com status HTTP tipado e `QueryRouter`;
- a decisão de ter enforcement determinístico de guardrail, hoje descartada por custo e excesso de bloqueio. Aí a API do LangChain4j, se estiver estável, pesaria a favor dele;
- a necessidade real de um provedor que o main não suporte.
