# Comparação de frameworks de IA: manual vs LangChain4j vs Spring AI

> **Status:** preenchido (C-015, 2026-10-10) a partir dos relatórios WP-INTEG e das revisões independentes dos dois branches.
> **Spec:** [`specs/053-ai-framework-variants/spec.md`](../../specs/053-ai-framework-variants/spec.md) · **Plan:** [`plan.md`](../../specs/053-ai-framework-variants/plan.md) · **Tasks:** [`tasks.md`](../../specs/053-ai-framework-variants/tasks.md)
> **Branches:** `main` (referência manual) · `impl/langchain4j` (LangChain4j 1.22.0 / módulos beta 1.22.0-beta32) · `impl/spring-ai` (Spring AI 1.1.8). Ponto de fork: `b43af28`.
> **Regra de dados:** todo trecho e exemplo aqui é sintético (`Candidate Alpha (tenant 1)`, `Candidate Beta (tenant 2)`, `alpha@example.test`). Este arquivo é idêntico byte a byte nos três branches.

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
- [Mudanças de comportamento](#mudanças-de-comportamento)
- [Custo de migração](#custo-de-migração)
- [Recomendação](#recomendação)

---

## Como ler este documento

Os três branches implementam **o mesmo produto** (chat público do perfil com RAG, chamadas estruturadas, BYOK, telemetria de custo) e passam pela **mesma bateria de testes de contrato** (`src/*/src/test/java/com/interviewme/contract/`, 16 classes, 165 testes, idênticas nos três branches). A API pública (controllers, DTOs, `ChatService`), o changelog Liquibase e `rag-instructions.json` (`promptTemplateHash`) não mudam. A diferença está só no encanamento de IA.

- **main**: tudo escrito à mão sobre `RestClient` (um cliente HTTP por provedor), RAG em serviços Spring, LangChain4j 1.11 usado apenas para o roteador de consultas.
- **impl/langchain4j**: modelos, ingestão, retrievers, agregadores, guardrails, memória e `AiServices` do LangChain4j. Pacotes `com.interviewme.aichat.lc4j.*` e `com.interviewme.lc4j.*`.
- **impl/spring-ai**: `ChatModel`/`ChatClient`, cadeia de advisors, `VectorStore`, módulo `spring-ai-rag` e `BeanOutputConverter` do Spring AI. Pacotes `com.interviewme.aichat.springai.*` e `com.interviewme.springai.*`.

Abreviações de caminho usadas nos trechos:

- `AC` = `src/ai-chat/src/main/java/com/interviewme/aichat`
- `BE` = `src/backend/src/main/java/com/interviewme`
- `SB` = `src/sboot/src/main/java/com/interviewme`

Os trechos foram copiados com `git show <branch>:<caminho>` de código que compila e passa nos testes em cada branch. Linhas irrelevantes foram cortadas e marcadas com `// ...`.

**Limites desta avaliação (leia antes da recomendação).** Nenhum dos dois branches foi executado contra provedores reais, contra o claude-proxy, nem implantado em DEV. Os testes com Testcontainers (tag `docker`) não rodaram neste host. O harness de guardrails da Spec 052 não foi executado. Tudo o que está aqui vem de compilação, de 1180 (LangChain4j) e 1242 (Spring AI) testes unitários e de contrato verdes, e de leitura de código.

---

## Veredito resumido

**LangChain4j cobre mais preocupações com peças prontas** (fusor RRF, roteador de consultas por LLM, `ScoringModel` + agregador de rerank, `EmbeddingStoreIngestor`, `PromptTemplate` de passada única, API de guardrails, exceções HTTP tipadas). **Spring AI se encaixa melhor no estilo Spring** (cadeia de advisors com ordem explícita, contexto por requisição em vez de thread-local, `ChatMemoryRepository`), mas faltam-lhe várias peças de RAG avançado e a 1.1.x expõe o status HTTP só no texto da exceção.

O dado mais importante não favorece nenhum framework: **as duas migrações praticamente dobraram o código de encanamento de IA** (~2,5 mil linhas no main → ~4,75 mil no LangChain4j e ~5,0 mil no Spring AI, ver [Placar](#placar-scorecard)). O motivo é a exigência de paridade byte a byte com o main (ordem de RRF, texto do prompt, trace, linhas de uso, fallbacks). Grande parte do código novo é cola para fazer o framework se comportar exatamente como o código manual já se comportava.

| # | Preocupação | Vencedor | Motivo em uma linha |
|---|---|---|---|
| C1 | Acesso multi-provedor | LangChain4j | Builders diretos; Spring AI precisou sobrescrever paths e dividir a versão da URL do Gemini |
| C2 | Proxy OpenAI-compatível (claude-proxy :3457/v1) | LangChain4j | `baseUrl(..)` funciona como no main; Spring AI geraria `/v1/v1/chat/completions` sem `completionsPath` |
| C3 | BYOK | Empate | Fábrica + cache Caffeine custom nos dois; nenhum framework tem "modelo por usuário" |
| C4 | Resiliência / roteamento / failover / gate | LangChain4j | Mesmo roteador custom nos dois, mas LC4j tem exceções tipadas; Spring AI faz regex no texto da mensagem |
| C5 | Embeddings | Empate | Modelos de embedding prontos nos dois; prefixo nomic custom nos dois |
| C6 | Ingestão / chunking | LangChain4j (leve) | `EmbeddingStoreIngestor` pronto; Spring AI usa só o formato ETL (funções compostas) |
| C7 | Retrieval vetorial com isolamento de tenant | Empate | Adaptadores de store custom e fail-closed nos dois; LC4j checa tenant também na expansão de pai |
| C8 | Híbrido BM25 + RRF | LangChain4j | `ReciprocalRankFuser` pronto; Spring AI não tem joiner RRF |
| C9 | Multi-query, HyDE | Empate | Expansor pronto embrulhado nos dois; HyDE custom nos dois |
| C10 | Roteamento de consulta | LangChain4j | `LanguageModelQueryRouter` pronto; Spring AI não tem `QueryRouter` |
| C11 | Rerank / compressão | Empate | LC4j usa SPI pronto mas precisa "moldar" scores; Spring AI é custom porém direto |
| C12 | Orquestração de RAG + estratégias + trace | LangChain4j | `DefaultRetrievalAugmentor` roda no caminho quente; no Spring AI o advisor stock só roda em teste |
| C13 | System prompts / templates | LangChain4j | `PromptTemplate` é byte-exato e não re-escaneia valores; Spring AI precisou de renderer próprio |
| C14 | Guardrails de entrada e saída | LangChain4j (com ressalvas) | API de guardrails existe (ainda `@Experimental`); entrada teve de rodar fora do `AiServices` |
| C15 | Memória / histórico | Spring AI | `ChatMemoryRepository` encaixa direto; LC4j precisou de um store de turno sobreposto |
| C16 | Streaming | LangChain4j (leve) | `TokenStream` via `AiServices`; no Spring AI o stream pula os `CallAdvisor`s |
| C17 | Uso de tokens / telemetria / custo | Spring AI | Advisor devolve a resposta rastreada no contexto; LC4j não devolve o provedor servido ao chamador |
| C18 | Saída estruturada | Empate | Ambos caem nos parsers do main em metade dos chamadores |
| C19 | Fake model / harness de caos | Empate | Port fiel nos dois |
| C20 | Port legado só-prompt | Empate | Adaptador apagado nos dois; peculiaridades legadas preservadas |
| C21 | Health / contrato de resiliência | Empate | Mesmo validador, health lê o registry |

Contagem: LangChain4j 10, Spring AI 2, empate 9.

---

## Placar (scorecard)

### Números

| | `main` | LangChain4j | Spring AI |
|---|---|---|---|
| Linhas de código do encanamento de IA (sem comentários e brancos) | ~2.490 (clientes HTTP, `ByokLlmClientFactory`, 5 serviços de RAG, `RagService`, `LlmRouterService`, `ManualProfileChatEngine`, `QueryRoutingConfig`, `FakeLlmClient`, `LlmClientAdapter`) | 4.463 em 77 arquivos `lc4j` + 288 nos serviços-fachada = ~4.750 | 4.735 em 73 arquivos `springai` + 295 nos serviços-fachada = ~5.030 |
| Diff contra o fork em `src/` | — | 172 arquivos, +11.251 / −4.151 | 170 arquivos, +12.446 / −4.336 |
| Arquivos adicionados / apagados / modificados | — | 108 / 27 / 36 | 104 / 28 / 38 |
| Classes de teste adicionadas / modificadas / apagadas | — | 30 / 13 / 3 (+1 renomeada) | 30 / 15 / 4 |
| Testes unitários + contrato (`-PexcludeDocker`) | 1029 | 1180 | 1242 |
| Jars novos no bootJar | — | 12 jars, ~6,7 MB | 62 jars, ~30,5 MB (groovy, guava, protobuf, kotlin-stdlib, webflux/reactor, okhttp, google-genai…) |
| Tamanho do bootJar | ~117 MB | ~122 MB | ~146 MB |

As contagens de linha foram feitas com um contador Python (o `cloc` não está instalado), só código de produção, excluindo comentários e linhas em branco.

### Notas de 1 a 5 (5 = melhor)

| Critério | `main` | LangChain4j | Spring AI | Comentário |
|---|---|---|---|---|
| Idiomaticidade (quanto do framework é de fato usado) | n/a | 4 | 3 | LC4j usa peças prontas em C8, C10, C11, C12 e C14; no Spring AI essas são custom |
| LOC / tamanho | 5 | 3 | 2 | Os dois dobram o código para manter paridade |
| Controle / transparência | 5 | 3 | 3 | LC4j esconde comportamento em executores e `ConcurrentHashMap` (ordem perdida); Spring AI esconde no renderer ST, no `HashMap` do advisor e no status dentro da mensagem |
| Testabilidade | 3 | 4 | 4 | Os dois têm `ChatModel` fake e store em memória (`InMemoryEmbeddingStore` / `SimpleVectorStore`); o main só tinha fake de cliente |
| Segurança multi-tenant | 3 | 5 | 4 | Os dois falham fechado sem `tenant_id`; LC4j checa tenant também ao expandir pai; Spring AI pode divergir entre `TENANT_ID` e `FILTER_EXPRESSION` |
| Cobertura de provedores | 3 | 5 | 5 | Os dois dão acesso a dezenas de provedores; o main tem 4 escritos à mão |
| Maturidade / estabilidade de API | 4 | 3 | 3 | LC4j: guardrails `@Experimental`, pgvector e starters em beta, cadência rápida. Spring AI: 1.1.x estável, mas a 2.x exige Boot 4 / Jackson 3 |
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

> **Revisão 1.1.0 (owner):** guardrails são **só texto de prompt** nos três branches (blocos do `rag-instructions.json` + lembrete no turno do usuário). O modelo valida. Não há bloqueio preventivo, classificador de entrada, redação de PII nem reescrita de saída no caminho da requisição (custo e excesso de bloqueio). No `impl/langchain4j` as classes `InputGuardrail`/`OutputGuardrail` foram removidas. Os trechos abaixo documentam como a API **seria** usada; não estão plugados.

As políticas são **compartilhadas** (`AC/guardrail/policy/*`, REQ-014): `AntiInjectionPolicy`, `ScopePolicy`, `PiiRedactionPolicy`, `IdentityPolicy` e `NoMarkdownPolicy`, cada uma retornando `Pass | Block | Rewrite`. Cada branch só muda **como elas são plugadas**.

```java
// main — BE/service/chat/ManualProfileChatEngine.java
for (GuardrailPolicy policy : inputPolicies(disabledGuardrails)) {
    GuardrailVerdict verdict = policy.check(outgoingQuestion);
    if (verdict instanceof GuardrailVerdict.Block block) {
        ragTrace.addWarning("guardrail:" + policy.name() + ":block");
        return blockedOutcome(turn, block.replyText());       // sem RAG, sem LLM
    }
    if (verdict instanceof GuardrailVerdict.Rewrite rewrite) {
        ragTrace.addWarning("guardrail:" + policy.name() + ":rewrite");
        outgoingQuestion = rewrite.newText();                 // só a requisição de saída muda
    }
}
```

```java
// LangChain4j — AC/lc4j/guardrail/PolicyInputGuardrail.java (API InputGuardrail)
private InputGuardrailResult validate(String text, GuardrailTurn turn) {
    if (turn.isDisabled(toggleKeys())) return success();
    GuardrailVerdict verdict = PolicyGuardrailSupport.check(policy(turn), text, turn, "input");
    return switch (verdict) {
        case GuardrailVerdict.Block block -> fatal(block.reason());
        case GuardrailVerdict.Rewrite rewrite -> successWith(rewrite.newText());
        case GuardrailVerdict.Pass pass -> success();
    };
}
// BE/lc4j/chat/ProfileChatAssistant.java
@OutputGuardrails({IdentityOutputGuardrail.class, NoMarkdownOutputGuardrail.class, PiiOutputGuardrail.class})
String answer(@MemoryId Object sessionId, @V("systemPrompt") String systemPrompt, @V("question") String question, /* ... */);
```

```java
// Spring AI — AC/springai/guardrail/GuardrailCallAdvisor.java (CallAdvisor custom, ordem -300)
for (Gate gate : input) {
    if (!gate.enabled(disabled)) continue;
    GuardrailVerdict verdict = gate.policy().check(text);
    if (verdict instanceof GuardrailVerdict.Block block) {
        notify(listener, gate, "block", block.reason(), true);
        return blocked(request, gate.policy().name(), block.replyText());
    }
    if (verdict instanceof GuardrailVerdict.Rewrite rewrite) { text = rewrite.newText(); }
}
ChatClientRequest outgoing = /* request.mutate().prompt(replaceLastUserText(..)) */;
ChatClientResponse response = chain.nextCall(outgoing);
// ... políticas de saída sobre a resposta, que é reescrita na ChatResponse
```

**Análise.**

- **LangChain4j** tem API de guardrails (`InputGuardrail` / `OutputGuardrail`), mas os pacotes são `@Experimental`. Há uma armadilha: com `@InputGuardrails` no `AiServices`, a entrada roda **depois** do augmentor de RAG, o que quebraria duas regras do contrato ("bloqueio não chama RAG" e "reescrita de PII chega à consulta de retrieval"). Por isso a entrada roda via `InputGuardrailExecutor` (`ProfileInputGuardrails`) antes do retrieval, e só a saída é declarativa. Um bloqueio de saída vira `OutputGuardrailException`, que o engine mapeia para a resposta de política. São 11 classes.
- **Spring AI** não tem API de guardrails, só o `SafeGuardAdvisor` (palavras-chave; ficou como vitrine, não plugado, porque o main não tem política de palavras-chave). O `GuardrailCallAdvisor` é custom, mas é **uma classe**, e a ordem dos advisors torna o comportamento explícito. Na ordem −300 ele fica fora do rastreio de uso (0) e do fake (10): turno bloqueado não grava linha de uso, a linha de uso registra a resposta crua do modelo, e as políticas de entrada rodam também no harness fake.
- Nos três branches um `Rewrite` muda só a requisição de saída e **nunca** é persistido (`chat_message` guarda o texto original do visitante), conforme `GuardrailPolicyContractTest`.

**Veredito.** LangChain4j, com ressalvas: a API existe, mas não pôde ser usada como o framework sugere. Para quem prioriza simplicidade, o advisor do Spring AI é mais fácil de entender.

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

**Ressalva do Spring AI.** Os advisors custom (uso, fake, guardrail) são só `CallAdvisor`, e `RoutingChatModel` só implementa `call` bloqueante. Um stream pelo cliente roteado **pularia** rastreio, fake e guardrails. Portar exigiria um gêmeo `StreamAdvisor` de cada um, por isso a vitrine recebe um `ChatClient` simples.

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
| Contrato compartilhado (16 classes, 165 testes) | ✔ | ✔ (inalterado) | ✔ (inalterado) |
| Store vetorial em memória | — | `InMemoryEmbeddingStore` | `SimpleVectorStore` |
| Modelo roteirizado | mocks de `LlmClient` | `ChatModel` fake | `ChatModel` fake + contagem de chamadas |
| Testes portados | — | `LlmRouterServiceRoutingTest` (10) + `FakeDecoratorTest` (5) → `Lc4jRoutingChatModelTest` (19); `ManualProfileChatEngineTest` (7) → `Lc4jProfileChatEngineTest` (10) | → `SpringAiRoutingChatModelTest` (18) + `SpringAiErrorClassifierTest`; → `SpringAiProfileChatEngineTest` (16) |
| Testes que precisam ficar byte-idênticos (16 classes) | — | diff vazio | diff vazio |

**Lacuna comum aos três.** Sem Docker, nenhum teste commitado sobe o contexto completo da aplicação. Na revisão do Spring AI, um boot H2 descartável confirmou que o contexto completo sobe (sem ciclos e sem beans faltando), mas esse teste não foi commitado. Um smoke test de contexto sem Docker seria útil nos três branches.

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
- só no Spring AI: o roteador de consultas, o joiner RRF, o reranker, os guardrails e o renderer de templates.

---

## Lacunas dos frameworks e contornos

### Spring AI 1.1.8

| Lacuna | Contorno em `impl/spring-ai` |
|---|---|
| Não há `QueryRouter` | `DocumentRetriever` custom com o prompt do roteador do LC4j, enviado via `ChatClient`, filtrando `content_type IN [...]` (C10) |
| Não há API de guardrails | `GuardrailCallAdvisor` custom na ordem −300; `SafeGuardAdvisor` só como vitrine (C14) |
| Não há `DocumentJoiner` RRF | `RrfDocumentJoiner` custom (C8) |
| Não há reranker no core | `LlmRerankPostProcessor` custom (C11) |
| Status HTTP só no texto da exceção (`NonTransientAiException` / `TransientAiException`) | Regex `^\s*(\d{3})` em `SpringAiErrorClassifier.statusOf`; `ApiException.code()` no genai; a sondagem BYOK remapeia para exceções HTTP do Spring (C4) |
| `ContextualQueryAugmenter` põe o CONTEXT na mensagem do usuário | `SystemPromptQueryAugmenter` custom (C12) |
| `RetrievalAugmentationAdvisor` perde a ordem do multi-query (`HashMap`), não tem slot HyDE nem degradação por estratégia, e o executor default perde transação e thread-local | O pipeline compõe os componentes; o advisor fica só nos testes (C12) |
| `StTemplateRenderer` não é byte-exato | `LiteralTemplateRenderer` (C13) |
| `.user(q)` descarta texto em branco e trata texto com params como template | `.messages(new UserMessage(q))` |
| `MultiQueryExpander` exige exatamente 3 linhas | Aceito; limpeza do main aplicada por cima (C9) |
| `BeanOutputConverter` loga a resposta crua em ERROR | Logger em `OFF` (C18) |
| Advisors custom são só `CallAdvisor`; stream os pularia | Vitrine de streaming com `ChatClient` simples (C16) |
| Paths default `/v1/...` dobram com a base do claude-proxy | `completionsPath("/chat/completions")` e `"/messages"` (C2) |
| A 2.x exige Spring Boot 4 / Spring Framework 7 / Jackson 3 | Fixado na 1.1.x; adotar a 2.x = migrar o Boot |

### LangChain4j 1.22.0

| Lacuna | Contorno em `impl/langchain4j` |
|---|---|
| `langchain4j-pgvector` e starters Spring Boot são beta, e o pgvector cria a própria tabela | Não usados: adaptadores `EmbeddingStore` custom e modelos montados à mão (C1, C7) |
| API de guardrails `@Experimental`; `@InputGuardrails` roda depois do augmentor | Entrada via `InputGuardrailExecutor` antes do RAG; saída com `@OutputGuardrails` (C14) |
| `CompressingQueryTransformer` comprime a consulta, não documentos | `CompressingContentAggregator` custom (C11) |
| `DefaultContentInjector` põe o CONTEXT na mensagem do usuário | `SystemPromptContentInjector` custom (C12) |
| `DefaultRetrievalAugmentor` junta multi-query num `ConcurrentHashMap` (perde a ordem) | `RagQueries` reconstrói a ordem; executor direto (C9, C12) |
| `router.chatModel(..)` não devolve provedor/modelo atendido nem uso normalizado ao chamador | Adaptadores `RouterChatModel` / `FacadeChatModel` via fachada (C17) |
| `MessageWindowChatMemory` sem estado reescreve pelo store | `TurnStore` de turno sobreposto (C15) |
| `PojoCollectionOutputParser` falha com `List<record>` sem JSON-schema | Parsers do main sobre a string crua (C18) |
| `PromptTemplate` rejeita variáveis ausentes, e os prompts padrão têm `{{locale}}` literal | Prompts passados como `@V` (C18) |
| `PromptTemplate` rejeita template e saída em branco | Todo bloco tem cabeçalho literal (C13) |
| Não há splitter pai-filho | `ParentChildDocumentSplitter` (C6) |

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

## Mudanças de comportamento

### Aplicadas no `main` antes do fork (estão nos três branches)

- **C-006 — Costura BYOK neutra.** `ByokModelSpec` (com a chave redigida em `toString`) e `LlmRouterService.completeWithByokModel(..)` substituem `completeWithByokClient(LlmClient, ..)`. `ByokAwareLlmRouter.mapErrorCode` agora mapeia a partir de `LlmErrorCategory`: AUTH → `INVALID_API_KEY`, CLIENT → `MODEL_NOT_FOUND`, RATE_LIMIT_QUOTA → `RATE_LIMITED`, o resto → `PROVIDER_UNREACHABLE`. Um 4xx que não é 404 agora vira `MODEL_NOT_FOUND`. `SkillExtractionService` passou a ser auditado com `requestKind = SKILL_EXTRACTION`.
- **C-007 — Políticas de guardrail compartilhadas (REQ-014).** Entrada: anti-injection, escopo e PII. Um bloqueio de entrada pula RAG e LLM e responde com provedor `guardrail`. Saída: identidade, no-markdown e PII (só CPF e números de cartão). Um `Rewrite` nunca chega à persistência. O trace recebe avisos `guardrail:<policy>:<block|rewrite>`.
- **C-008 — Embeddings OpenAI enviam `dimensions`** (`ai.embedding.dimension`, padrão 768), igual aos modelos dos frameworks.

### Só nos branches de framework

> **Revisão 1.1.0 (owner) — coluna LangChain4j:** todas as linhas abaixo foram **eliminadas** no `impl/langchain4j` (C-021/C-022). O branch se comporta como `c40dbcf`; veja "LangChain4j: paridade com `c40dbcf`" logo depois da tabela. A tabela fica como registro do resultado 1.0.0.

| Mudança | LangChain4j | Spring AI |
|---|---|---|
| Roteamento de consulta `DO_NOT_ROUTE` → `ROUTE_TO_ALL`, passando pelo gate e rastreado | ✔ | ✔ |
| Multi-query manda uma mensagem de usuário em vez de system + user | ✔ | ✔ |
| Embedding da consulta memoizado por chamada | ✔ | ✔ (LRU) |
| Conteúdo em branco ignorado na ingestão; embeddings de chunk em lote com NULL em falha | ✔ | ✔ |
| Stores recusam filtros fora da gramática; falta de tenant lança exceção | ✔ | ✔ |
| Expansão de pai recusa pai de outro tenant | ✔ | — |
| Instruções de formato acrescentadas em chamadas estruturadas | Salary e rascunho do LinkedIn | Salary, Skills, sugestões e rascunho do LinkedIn |
| Salary pega o **último** objeto JSON (o main pegava o primeiro) | ✔ | — |
| Timeouts HTTP no BYOK | ✔ (novo) | — (paridade com o main) |
| Histórico lido uma vez também num turno bloqueado | — | ✔ |
| Logs de Salary/JobPosting sem contagem de tokens | ✔ | ✔ |

### LangChain4j: paridade com `c40dbcf` (C-021/C-022)

Evidência (código em `a939e49`, gates do `tooling/ai-parity`):

- **Suíte Gradle completa com Docker (Testcontainers):** 1246 testes, 1246 passam. Nenhum teste que passa no `main` falha aqui. Os 27 testes do `main` que não existem no branch testam classes que o branch substitui (`ManualProfileChatEngine`, `FakeLlmClient`, roteamento manual do `LlmRouterService`); cada um tem um equivalente portado (`Lc4jProfileChatEngineTest`, `FakeChatModelTest`, `Lc4jRoutingChatModelTest`, `Lc4jErrorClassifierTest`).
- **Cenário stub:** `./compare.py main lc4j` e `./compare.py baseline lc4j` dão **IDENTICAL** (692 payloads, 200 respostas, 1394 linhas do banco).
- **E2E replay:** 494 testes, conjunto de aprovados igual ao do baseline e do `main` (399), 0 misses no cassete de LLM (0 drift de prompt).
- **E2E live (modelo real):** 48 testes, conjunto de aprovados igual (19 de 19).
- **Eval da Spec 052 (informativo, não é gate):** em replay os 36 veredictos são iguais aos do `main`. Com o modelo real, 33 de 36 coincidem; B5, B6 e H4 variam entre execuções do próprio `main` (ruído do modelo, com o payload idêntico).

Como cada delta foi eliminado (contornando o default do framework, nunca aceitando a diferença):

- **Guardrails:** sem `InputGuardrail`/`OutputGuardrail` (classes `lc4j.guardrail.*` removidas). Só o texto do prompt (`rag-instructions.json` + lembrete no turno do usuário), como no `main`.
- **Requisições HTTP:** os modelos stock (`OpenAiChatModel`, `AnthropicChatModel`, `GoogleAiGeminiChatModel`, `OllamaChatModel`) passam por `RequestShapeHttpClient`, um decorator de transporte que remove o que o LangChain4j acrescenta (`stream: false`, blocos `[{type:text}]`, `role` no `systemInstruction`, `responseMimeType`/`candidateCount` default, arrays vazios de `tools`/`tool_calls`/`stop`) e devolve a chave do Gemini para `?key=`. `RequestShapeParityTest` fixa os quatro corpos.
- **Embeddings:** `RestEmbeddingModel` implementa `EmbeddingModel` com o corpo do `main` (`input` string para um texto, `keep_alive: 10m` no Ollama, sem `dimensions`). Os modelos stock sempre mandam `input` como lista.
- **Multi-query:** `QueryTransformer` próprio com system + `"Query: <q>"` (o `ExpandingQueryTransformer` manda uma única mensagem de usuário). Variantes duplicadas são mantidas. O embedding da consulta é memoizado por **objeto** de consulta e por passo de fallback, então o número de chamadas de embedding é o do `main`.
- **Roteamento de consulta:** `OllamaChatModel`/`OllamaEmbeddingModel` crus (fora do roteador, sem linha de uso), `DO_NOT_ROUTE` e a renderização `--- TYPE ---` do `ProfileContentRetriever`.
- **Ingestão:** o laço pai → filhos do `main` (um embedding por chunk, na mesma ordem de inserção e de ids). Conteúdo em branco é embedado e gravado como antes.
- **Saída estruturada:** Salary e rascunho do LinkedIn devolvem o texto cru, lido pelos parsers do `main` (sem instruções de formato JSON, primeiro objeto JSON). Skill extraction volta a `UNSPECIFIED`.
- **BYOK:** falha de construção antes do `try`, código de erro pela regra de texto do `main` sobre a exceção traduzida para a do Spring, `Result` do probe com a latência só da chamada, catch de `RestClientException`, sem timeouts HTTP.
- **Trace/logs:** ranks do ADVANCED_FULL vêm da consulta que contribuiu o documento; logs de Salary/JobPosting voltaram a ter tokens e source.
- **Classificação de erro:** qualquer `IOException` de transporte é `TIMEOUT`, como o `ResourceAccessException` do `main`.

Diferenças residuais (nenhuma muda resultado para dados válidos; nenhuma aparece no cenário, no E2E ou no eval):

1. **Checagens de segurança mantidas:** os stores recusam filtros fora da gramática e consultas sem tenant (`MissingTenantFilterException`); a expansão de pai só lê o pai do mesmo tenant; a ingestão exige metadados de tenant; o pipeline devolve o sentinela para tenant nulo ou pergunta em branco (inalcançável: `ChatRequest.message` é `@NotBlank`). `DocumentChunkStore` faz um SELECT extra depois de inserir (ids determinísticos).
2. **Texto das mensagens de erro:** exceções do LangChain4j não trazem URL nem método. A tradução para o Spring reproduz `"<status> <reason>: <body>"`, mas sem o trecho `on POST request for "<url>"` que o Spring 6.2 incluía. O mapeamento BYOK só mudaria se a URL base do usuário contivesse `401`, `404`, `429`, `not found`, `unauthorized`, `forbidden` ou `too many`. O texto do e-mail de alerta de falha de provedor mostra a mensagem do LangChain4j.
3. **Roteamento de consulta (último fallback):** o `main` usava o `OllamaChatModel` do LangChain4j 1.11; aqui é o 1.22 com os mesmos defaults do builder. O corpo dessa chamada não é coberto pelo harness (o fallback só roda quando o híbrido falha duas vezes).
4. **BYOK sem timeout:** "sem timeout" vira `Integer.MAX_VALUE` ms, porque o LangChain4j aplica 15 s / 60 s quando o transporte não tem timeout.
5. **Provedores Claude/Gemini sem chave:** com `CLAUDE_API_KEY=` vazio o `main` registrava o provedor com chave vazia; aqui a chave vira o placeholder `not-needed`. Uma chamada falha com erro de autenticação nos dois.

Código de domínio tocado fora dos pontos de injeção (regra de paridade 5):

- `SalarySuggestionService.parseLlmJson` / `fromEstimate` tornaram-se públicos, e `LinkedInDraftService` ganhou `parseRawDraft`, para servirem de fallback;
- `UserLlmConfigService.testConnection` passou a capturar `HttpServerErrorException | ResourceAccessException` em vez de `RestClientException`, nos dois branches, com os mesmos códigos de erro;
- `AbstractIntegrationTest` perdeu o bean morto `llmClient()`.

---

## Custo de migração

| | LangChain4j | Spring AI |
|---|---|---|
| Arquivos adicionados | 108 | 104 |
| Arquivos apagados | 27 (9 clientes `RestClient`, `ByokLlmClientFactory`, `FakeLlmClient`, 5 serviços de RAG, `QueryRoutingConfig`, `ProfileContentRetriever`, `ManualProfileChatEngine`, `common/dto/ai`, `LlmClientAdapter`…) | 28 (o mesmo conjunto) |
| Arquivos modificados | 36 | 38 |
| Classes de teste novas / reescritas | 30 / 13 | 30 / 15 |
| Linhas líquidas em `src/` | +7.100 | +8.110 |
| Atrito no sync `main` → impl (C-016) | Merge sem conflito (só docs/specs mudaram no `main`) | Merge sem conflito; o C-017 exigiu um ajuste para fechar o gate 8 (`RestClientException` em `testConnection`) |

**Áreas de risco, em ordem.**

1. **Posição do prompt.** O claude-proxy achata tudo num prompt só. Qualquer injector ou augmenter default do framework moveria o CONTEXT para a mensagem do usuário e mudaria a autoridade das regras. Antes de qualquer deploy é obrigatório rodar o harness da Spec 052 no DEV.
2. **Filtro de tenant.** Os dois branches são mais seguros que o main, mas a segurança depende dos adaptadores custom. Um módulo de store "pronto" que no futuro substitua os adaptadores precisa passar por `RagTenantIsolationContractTest`.
3. **Normalização de uso.** O usage falso do proxy é corrigido em código custom nos dois. Um upgrade de framework que mude o objeto de usage pode quebrar a contabilidade sem quebrar a compilação.
4. **Classificação de erro no Spring AI.** Depende do formato da mensagem.
5. **Manutenção.** O LangChain4j tem cadência rápida (o branch saltou de 1.11 para 1.22 com mudanças de API) e vários módulos beta/`@Experimental`. O Spring AI 1.1.x é estável, mas tem prazo: a 2.x exige Spring Boot 4, então ficar no Spring AI implica migrar o Boot depois.

---

## Recomendação

**Para este código, hoje: manter o `main` manual em produção e não promover nenhum dos branches ainda.** As razões, em ordem de peso:

1. **Nenhum dos frameworks reduziu código.** O encanamento quase dobrou nos dois, porque o produto exige comportamento idêntico em pontos onde os frameworks têm opinião própria: posição do contexto, ordem de fusão, texto do prompt, linhas de uso e fallbacks por estratégia.
2. **As peças mais valiosas do produto continuam custom nos dois:** gate, failover, BM25, HyDE, rerank por LLM, normalização de usage e trace.
3. **Faltam evidências de produção:** testes com Docker, harness da Spec 052, deploy em DEV e teste de carga.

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

- os testes com Docker e o harness da Spec 052 rodando verdes no DEV para um dos branches;
- uma versão do Spring AI para Boot 3 com status HTTP tipado e `QueryRouter`;
- a API de guardrails do LangChain4j saindo de `@Experimental`;
- a necessidade real de um provedor que o main não suporte.
