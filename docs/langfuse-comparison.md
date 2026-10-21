# Telemetria de LLM: feita à mão (`main`) vs Langfuse (`impl/langfuse`)

> **Status:** revisão 1.0.0, 2026-10-21. Branch `impl/langfuse` a partir de `main` `03e7790` (app v1.91.1). O build está verde e os testes unitários passam. **Nada foi implantado nem ligado.** O Langfuse nunca rodou contra este código; o que foi provado está em [Como verificamos](#como-verificamos).
> **Branches irmãos:** `impl/langchain4j` e `impl/spring-ai` trocam o *encanamento* de IA e mantêm a telemetria manual ([`docs/ai-frameworks/COMPARISON.md`](ai-frameworks/COMPARISON.md)). Este branch faz o contrário: mantém o encanamento do `main` e troca a *telemetria, a auditoria e o custo* pelo Langfuse.
> **Fora da regra de paridade:** `impl/langfuse` não é um dos três branches de paridade da Spec 053. Ele muda de propósito o que o ledger grava (ver §3), então `UsageTrackingContractTest` foi adaptado aqui: as coordenadas de conversa e o `prompt_hash` deixam de ir para `llm_usage_event` e passam a ser atributos do trace. O resto dos testes de contrato roda sem mudança de comportamento; só os fixtures ganharam o parâmetro de observabilidade (no-op).
> **Base Langfuse:** v4.66.0 (lançada em 2026-10-20). A v4 saiu em 2026-07-29 e a v3 é legada, com patch de segurança até jan/2027. Na v4, a ingestão de traces é **só OTLP**: os endpoints legados `/api/public/ingestion` para trace, span e generation devolvem 400 ou 404.
> **Regra de dados:** todo exemplo aqui é sintético (`Visitor A`, `alpha@example.test`, `Candidate Alpha`). Nenhum dado de `chat_message`, `visitor`, `rag_audit` ou `visitor_chat_log` foi lido para escrever este documento.

## Sumário

- [Veredito em uma tela](#veredito-em-uma-tela)
- [1. O que o `main` faz hoje (inventário)](#1-o-que-o-main-faz-hoje-inventário)
- [2. O que o `impl/langfuse` faz](#2-o-que-o-impllangfuse-faz)
- [3. Decisão: o que foi substituído e o que ficou](#3-decisão-o-que-foi-substituído-e-o-que-ficou)
- [4. Por que OpenTelemetry e não o cliente Java](#4-por-que-opentelemetry-e-não-o-cliente-java)
- [5. A pegadinha do proxy: custo e tokens](#5-a-pegadinha-do-proxy-custo-e-tokens)
- [6. Infra: quanto custa hospedar o Langfuse](#6-infra-quanto-custa-hospedar-o-langfuse)
- [7. LGPD](#7-lgpd)
- [8. Ganhos e perdas](#8-ganhos-e-perdas)
- [9. Números do diff](#9-números-do-diff)
- [Como verificamos](#como-verificamos)
- [Como ligar (quando e se for o caso)](#como-ligar-quando-e-se-for-o-caso)
- [Para a palestra: takeaways e roteiro de slides](#para-a-palestra-takeaways-e-roteiro-de-slides)

Abreviações de caminho: `AC` = `src/ai-chat/src/main/java/com/interviewme/aichat`, `BE` = `src/backend/src/main/java/com/interviewme`, `SB` = `src/sboot/src/main/java/com/interviewme`. As linhas citadas são do `main` `03e7790`.

---

## Veredito em uma tela

**Com o Langfuse, o código de telemetria diminui e a tela fica muito melhor, mas a infra e a responsabilidade crescem.** O branch removeu cerca de 2,1 mil linhas de Java e 1,25 mil de frontend que existiam só para *ver* o que o LLM fez: o dashboard da Spec 049, o `rag_audit` da Spec 043/050 e o thread-local de contexto. No lugar entraram cerca de 1,45 mil linhas, das quais ~930 são o adaptador Langfuse. Em troca, o produto passa a depender de **seis containers novos** (web, worker, ClickHouse, Postgres, Redis, MinIO). O próprio Langfuse recomenda 4 cores e 16 GiB só para eles, o que é mais do que muita VPS que hoje roda o app inteiro.

Três coisas **não** migram, e o motivo é de arquitetura, não de preguiça:

1. **O que o produto *aplica* em tempo de execução fica no banco.** O orçamento BYOK, o cap mensal e o cap de tokens por sessão precisam ser transacionais, locais e independentes de um serviço externo. `llm_usage_event` continua sendo o ledger.
2. **O payload exato para replay fica no banco.** `visitor_chat_log.llm_request` é a fonte do playbook de guardrail (Spec 052). O que vai ao Langfuse passa por máscara, e um payload mascarado não reproduz o bug.
3. **Alerta e saúde ficam no app.** O e-mail de falha de provedor e o `/actuator/health` seguem lá, porque o Langfuse OSS não alerta.

Além disso, **o Langfuse não conserta a medição.** O claude-proxy mente sobre tokens, e o custo no Langfuse é a mesma estimativa que o `main` já calculava. Muda a tela, não a verdade.

| Critério | `main` (manual) | `impl/langfuse` |
|---|---|---|
| Ver **um** turno de ponta a ponta (retrieval → guardrails → geração → avaliação) | jsonb em `rag_audit.trace` + console de teste | **árvore de trace navegável** ✅ |
| Sessões, usuários e filtros ad hoc | SQL e o dashboard da Spec 049 (5 endpoints, 900 linhas de React) | **pronto** ✅ |
| Versão de prompt × qualidade | `prompt_hash` + `GROUP BY` no `rag_audit` | metadata `prompt_hash` como filtro; Prompt Management opcional |
| Scores (RAGAS) | colunas em `rag_audit` | **scores no trace**, com gráfico e comparação ✅ |
| Datasets e experimentos (Spec 052) | `run.py` → `results.jsonl` + relatório markdown | dataset + runs comparáveis na UI (script incluso) ✅ |
| Custo | estimativa por preço de lista, gravada na linha | **a mesma estimativa**, enviada como `cost_details` |
| Enforcement (BYOK, caps) | `llm_usage_event` | **`llm_usage_event`** (igual) |
| Alerta de falha de provedor | e-mail (`LlmFailureAlertListener`) | e-mail (igual) + evento WARNING/ERROR no trace |
| Retenção (90 dias) | `RagAuditPurgeScheduler` | **reescrita como código**: retenção automática é EE ou Cloud Pro |
| Esquecimento (LGPD art. 18) | `DELETE` na mesma transação | `DELETE` + chamada assíncrona à API do Langfuse (~15 min, sem confirmação) ⚠️ |
| Infra nova | nenhuma | 6 containers, ≥16 GiB recomendados ⚠️ |

---

## 1. O que o `main` faz hoje (inventário)

Tudo o que registra chamada de LLM, tokens, custo, latência, prompt, retrieval, guardrail e roteamento.

### 1.1 Tabelas

| Tabela | Changelog | Escrita por | Lida por | Conteúdo |
|---|---|---|---|---|
| `llm_usage_event` | `20260507060000-create-llm-usage-event.xml:32`, `20260818120000-alter-…-telemetry.xml` | `LlmUsageTrackingService.track` (`AC/service/LlmUsageTrackingService.java:80`) | `UsageQueryService`, `ByokAwareLlmRouter` (orçamento BYOK), `UsageController` (`/api/me/usage`), `UsageAdminController`, `LlmTelemetryRepository` (Spec 049) | tenant, user, source, provider, model, request_kind, tokens in/out/total, latency, **custo estimado** (`est_*_cost`, `priced`, `pricing_model`), **coordenadas de conversa** (`chat_session_id`, `session_kind`, `turn_index`), `prompt_hash` |
| `rag_audit` | `20260718213000-create-rag-audit.xml:18` + `…-ref`, `…-prompt-hash`, `…-ragas-metric-columns` | `RagAuditService.persist` (`BE/service/RagAuditService.java:86`, `@Async`) | `RagAuditController /api/chat/rag-audit/stats`; `ForgetMeRepository` (delete) | pergunta, `trace` jsonb completo (variantes, HyDE, docs por lane com scores, funil, latência por estágio, prompt final, breakdown de tokens), provider, model, tokens, custo, RAGAS (faithfulness, relevance, precision, recall, claims), `judge_model`, warnings |
| `visitor_chat_log` | `20260301031430-create-visitor-tables.xml:65` + `…-add-llm-request…` | `VisitorService.logChatMessage` (`BE/service/ChatService.java:154,225`) | VisitorsPage (dono do perfil vê a conversa), **playbook 052** (replay do `llm_request`) | mensagens do visitante e do bot + **payload exato** enviado ao LLM |
| `chat_message` | — | `ChatService.saveMessage` | produto (histórico) | `tokens_used`, `llm_provider`, `llm_model`, `latency_ms`, `llm_source` |
| `chat_session` | — | `ChatSessionTokenCapService` (`AC/service/ChatSessionTokenCapService.java:47,71`) | cap de 10 mil tokens em 24 h por sessão | contadores da janela |

### 1.2 Código

| Peça | Onde | O que faz |
|---|---|---|
| Ponto único de chamada | `AC/service/LlmRouterService.java:324` (`invoke`) | gate de concorrência (`:86`), decorator de falha da Spec 037, `usageTrackingService.track` (`:385`) |
| Roteamento, LB e failover (Spec 048) | `LlmRouterService.java:173` (`completeRouted`) | round-robin ponderado, failover de uma passada (openai = claude-proxy, codex = codex-proxy), `LlmProviderFailureEvent` (`:316`) |
| Alerta | `BE/listener/LlmFailureAlertListener.java:31` | e-mail com limiar, janela e cooldown por provedor |
| Saúde | `SB/config/LlmHealthIndicator.java:21` | `/actuator/health` |
| Contexto do turno | `AC/telemetry/LlmUsageContext.java:43` | thread-local com sessão, tipo, turno e hash, aberto em `ChatService.java:146` |
| Hash de prompt (Spec 050) | `AC/telemetry/PromptHash.java:47`; `BE/service/chat/ProfileChatPromptAssembler.java:52` | SHA-256 de `rag-instructions.json` (12 hex) |
| Custo | `AC/service/LlmPricingService.java`; `LlmUsageTrackingService.java:119` | preço de lista por modelo (`ai.pricing` no yml), snapshot na linha |
| Normalização de tokens | `AC/client/OpenAiUsage.java:12,54`; `ChatService.java:292` | substitui `prompt_tokens` "implausível" por estimativa chars/4 |
| Métricas | `LlmUsageTrackingService.java:57` | Micrometer `gen_ai.client.token.usage`, `…operation.duration`, `…cost.usd` |
| Trace de RAG (Spec 043/044) | `AC/service/RagTrace.java` | coletor mutável → `RagTraceDto` → console de teste (SSE) e `rag_audit.trace` |
| Auditoria + RAGAS | `BE/service/RagAuditService.java:56,140`; `AC/eval/RagasEvaluator.java:59` | persiste o turno e grava os scores (judge via router, `request_kind=RAGAS_EVAL`) |
| Retenção | `BE/service/RagAuditPurgeScheduler.java:60` | purge noturno de `rag_audit` (90 d) |
| Dashboard Spec 049 | `BE/controller/admin/TelemetryAdminController.java:57-167`; `AC/repository/LlmTelemetryRepository.java` (504 linhas de SQL); `frontend/src/pages/admin/TelemetryPage.tsx` (900 linhas) | overview, conversas, drill-down, CSV, backfill de custo |
| Esquecimento | `BE/consent/ForgetMeService.java` | apaga chat, `rag_audit`, `visitor_chat_log` etc. na mesma transação |
| Harness de guardrail | `specs/052-…/run.py:185` (`judge`) | 36 casos em `test-set.json`, juiz heurístico, `results.jsonl` + `report.md` |
| Proxy (fora do repo) | logs e estatísticas do próprio processo do proxy | p50/p90/p99, inflight, pico, taxa de erro **do lado do proxy** |

---

## 2. O que o `impl/langfuse` faz

### 2.1 A árvore de um turno

```
trace "public-profile-chat"   session=cs-3f9a…  user=v-81c0…  tags=[public-chat]
│   metadata: tenant=t-…, session_kind=PROFILE, turn_index=3, prompt_hash=a1b2c3d4e5f6, outcome=LLM
├── rag.retrieve                 [retriever]  resolved_path, funnel, stage_latencies_ms, docs+scores
│   ├── llm.rag_multi_query      [generation] (quando ligado)
│   ├── llm.rag_hyde             [generation] (quando ligado)
│   └── llm.rag_rerank           [generation] (quando ligado)
├── guardrails.prompt            [guardrail]  disabled=none, sandwich_reminder=true, experimental=false
├── llm.profile_chat  attempt=1  [generation] provider=codex  level=ERROR  error_category=SERVER
├── llm.failover                 [event]      WARNING "codex failed (SERVER), trying openai"
├── llm.profile_chat  attempt=2  [generation] provider=openai model=claude-sonnet-5
│                                             usage {input,output,total}  cost_details  gate_wait_ms
└── rag.evaluate                 [evaluator]  (async, retomado no mesmo trace)
    ├── llm.ragas_eval …         [generation]
    └── scores: ragas.faithfulness, ragas.answer_relevancy, ragas.context_precision, ragas.context_recall
```

O failover está testado (`LlmRouterServiceLangfuseTraceTest`), e a árvore inteira, com o atributo exato de cada nó, também (`LangfuseObservabilityTest`).

### 2.2 Peças novas

| Peça | Arquivo | Linhas |
|---|---|---|
| Porta (interface), no-op, tipos | `AC/observability/{LlmObservability,ObservedSpan,TraceRef,TraceInfo,GenerationInfo,…}.java` | ~230 |
| Máscara de PII no cliente | `AC/observability/ContentMasker.java` | 75 |
| Pseudônimos HMAC | `AC/observability/Pseudonymizer.java` | 63 |
| Adaptador OTel → Langfuse | `AC/observability/langfuse/LangfuseObservability.java` | 408 |
| Scores, lookup e delete por API | `…/langfuse/LangfuseApiClient.java` | 173 |
| Wiring (desligado por padrão) | `…/langfuse/LangfuseConfiguration.java`, `LangfuseProperties.java` | 185 |
| Esquecimento e retenção | `…/langfuse/LangfuseErasure.java`, `LangfuseRetentionPurge.java` | 120 |
| RagTrace → span | `BE/service/RagTraceExport.java` | 63 |
| RAGAS → scores | `BE/service/TurnEvaluationService.java` | 93 |
| Instrumentação no router | `LlmRouterService.java` | +90 |
| Turno como trace | `ChatService` +61/−27, `JobFitChatService` +26/−12, `ApplicationChatService` +32/−21 | |
| Retrieval e guardrails como spans | `BE/service/chat/ManualProfileChatEngine.java` (o seam da Spec 053 C-005, onde o `main` faz RAG, prompt e chamada) | +63/−10 |
| Stack self-hosted | `src/others/langfuse/docker-compose.yml`, `.env.example` | 220 |
| Dataset da Spec 052 | `tooling/langfuse/push_052_dataset.py` | 78 |

A instrumentação no router cabe em ~90 linhas porque o `main` tem **um** ponto de passagem (`LlmRouterService.invoke`). Com um framework, o equivalente seria plugar o observability dele. O Spring AI, por exemplo, exige um `ChatModelCompletionContentObservationFilter` só para o prompt aparecer no Langfuse.

---

## 3. Decisão: o que foi substituído e o que ficou

| # | Item do `main` | Decisão | Por quê |
|---|---|---|---|
| 1 | `llm_usage_event`: tenant, user, source, kind, **tokens** | **Mantido** | É ledger de **enforcement**: o orçamento BYOK (`ByokAwareLlmRouter`), o `/api/me/usage` e o admin usage leem daqui. Precisa ser transacional e local, e não pode depender do Langfuse estar de pé. |
| 2 | `llm_usage_event`: custo estimado, `priced`, `pricing_model`, `chat_session_id`, `session_kind`, `turn_index`, `prompt_hash` (Spec 049/050) | **Substituído** (para de gravar; as colunas ficam) | São analytics. Viram `cost_details`, `sessionId` e trace metadata. Não há migração destrutiva no branch: o histórico continua legível e o `DROP` fica para depois da janela de retenção. |
| 3 | Dashboard Spec 049 (`TelemetryAdminController`, `LlmTelemetryService`, `LlmTelemetryRepository`, DTOs, `TelemetryPage.tsx`, rota, nav, i18n) | **Substituído** (removido) | É exatamente o que a UI do Langfuse entrega: sessões, custo por dimensão, série diária, drill-down. |
| 4 | `LlmUsageContext` (thread-local do turno) | **Substituído** | O contexto OTel do trace *é* o contexto do turno. Tudo que roda dentro aninha sozinho, e o try-with-resources fecha. |
| 5 | `rag_audit` (escrita, entidade, repo, `/stats`, purge) | **Substituído** | O trace do turno carrega o mesmo conteúdo. Os scores RAGAS viram scores do Langfuse. A tabela fica: o histórico continua apagável pelo forget-me. |
| 6 | `RagasEvaluator` (Spec 050, faithfulness por claim) | **Mantido** (o cálculo); **substituído** (onde grava) | O LLM-as-judge do Langfuse roda no *worker do Langfuse*, com uma "LLM connection" que exige saída estruturada. Isso significa apontar o worker para o claude-proxy e reescrever a métrica como prompt de avaliador. Vale como próximo passo, não como troca no mesmo PR. |
| 7 | `RagTrace` + console de teste (Spec 043/044, SSE) | **Mantido** | É UX do operador em tempo real dentro do app. Agora também alimenta o span de retrieval. |
| 8 | `visitor_chat_log` (inclui `llm_request`) | **Mantido** | É feature (o dono do perfil vê as conversas) e é a fonte de **replay exato** do playbook 052. O Langfuse recebe a versão mascarada, que não reproduz o bug. |
| 9 | `chat_message` (provider, model, tokens, latência) | **Mantido** | Dado de produto. |
| 10 | `ChatSessionTokenCapService` | **Mantido** | Enforcement. |
| 11 | `LlmFailureAlertListener` (e-mail) e `LlmHealthIndicator` | **Mantidos** + eventos no trace | O Langfuse OSS não tem alerta. O failover agora também aparece como evento WARNING no trace. |
| 12 | Métricas Micrometer `gen_ai.*` | **Mantidas** (tokens e duração); **removida** (custo) | São grátis, locais e servem a Prometheus. O custo foi para o Langfuse. |
| 13 | `promptTemplateHash` | **Mantido** | Vira `prompt_hash` como trace metadata e serve de filtro. O Prompt Management do Langfuse fica como opção: o gate da Spec 052 exige o prompt no git, com teste. |
| 14 | Monitoramento do proxy (logs e estatísticas do processo, fora do repo) | **Mantido** | O Langfuse só vê o lado do app. Subprocesso órfão, inflight do proxy e rate limit do plano Max são invisíveis para ele. |
| 15 | Harness 052 (`run.py`) | **Mantido** + dataset | O `push_052_dataset.py` publica os 36 casos sintéticos de `test-set.json` como dataset. Gravar os runs como experimentos é o próximo passo. |
| 16 | `ForgetMeService` | **Mantido** + apaga traces | O DB continua sendo a parte autoritativa. O Langfuse é apagado de forma assíncrona e best-effort. |

Mudança colateral: as chamadas laterais de RAG agora gravam `request_kind` `RAG_HYDE`, `RAG_MULTI_QUERY`, `RAG_RERANK` e `RAG_COMPRESSION` em vez de `UNSPECIFIED`. Isso nomeia as generations e também melhora o breakdown por tipo no admin usage.

---

## 4. Por que OpenTelemetry e não o cliente Java

| Opção | Situação em 2026-10 | Veredito |
|---|---|---|
| **OTLP/HTTP direto** (`/api/public/otel/v1/traces`) | Na v4 é o **único** caminho de ingestão de traces. Aceita protobuf e JSON; **gRPC não**. Exige `Authorization: Basic base64(pk:sk)` e `x-langfuse-ingestion-version: 4`. Sem esse header, os dados levam 10–15 min para aparecer. | **Escolhido.** |
| `langfuse-java` 0.3.0 | Cliente REST gerado (prompts, datasets, scores, models). **Não ingere traces.** O README manda usar OTel. | Não serve para trace. Para score, 30 linhas de `RestClient` bastam. |
| Agent / auto-instrumentação OTel | Mandaria todo JDBC, HTTP e Hikari para o ClickHouse | Rejeitado: volume e minimização (LGPD art. 6º III). |
| Integração Spring AI / LangChain4j | Spring AI: há guia oficial. LangChain4j: só Quarkus; para Spring não há guia. | Não se aplica ao `main`, que não usa framework no caminho de chat. |

Detalhes que importam:

- **`SdkTracerProvider` dedicado e não global.** Só os spans criados de propósito saem do app.
- **Sender JDK** (`opentelemetry-exporter-sender-jdk`) no lugar do OkHttp, para não puxar okhttp e kotlin-stdlib. O jar cresceu ~1,1 MB (12 jars `io.opentelemetry` 1.49.0, versão do BOM do Boot).
- **`BatchSpanProcessor`**: a exportação roda em thread própria, então o request nunca espera o Langfuse. Se o Langfuse cair, os spans são descartados quando a fila (2048) enche e o chat não percebe. Isso é bom para o visitante e ruim para a auditoria: no `main`, o `rag_audit` falhava junto com o banco, isto é, quase nunca.
- **Atributos duplos.** Os `langfuse.*` alimentam o modelo de dados do Langfuse e os `gen_ai.*` mantêm os spans legíveis em qualquer backend OTel. Trocar de fornecedor custa uma URL.

---

## 5. A pegadinha do proxy: custo e tokens

O caminho de produção é `app → claude-proxy (:3457) → claude --print` (plano Max), com failover para o `codex-proxy (:3458) → codex exec`. Esse caminho tem três defeitos que **nenhuma ferramenta de observabilidade corrige**:

1. **Tokens.** A ponte frequentemente devolve `prompt_tokens` zerado ou absurdo. O `main` já compensa em dois lugares:
   - `OpenAiUsage.from`/`isImplausible` (`AC/client/OpenAiUsage.java:12,54`): se o número reportado for menor que 50% ou maior que 10× da estimativa chars/4, a estimativa vence;
   - `ChatService.fillFinalTrace` (`:292`) estima de novo para o custo do console.

   O branch manda ao Langfuse **o número já normalizado** (`usage_details`). Se nada fosse enviado, o Langfuse tentaria inferir pelo tokenizer do modelo, e para `claude*` a própria documentação diz que o tokenizer é **impreciso para Claude 3 em diante**.
2. **Custo.** O custo marginal real do plano Max é ~0. O que existe é uma **estimativa por preço de lista** (`ai.pricing`). O branch envia `cost_details` explícito, calculado pelo mesmo `LlmPricingService`, com `cost_basis=list-price-estimate`. Custo explícito prevalece sobre o inferido no Langfuse, então nenhuma "model definition" que por acaso case com `claude-sonnet-5` vai inventar outro número. O `gpt-5.1-codex-mini` (failover) não tem preço na tabela: sai `cost_basis=unpriced`, igual ao `priced=false` do `main`.
3. **Modelo e parâmetros.** O proxy ignora `max_tokens` e `temperature`. O `model` da resposta é cosmético, e quem respondeu de fato só se descobre perguntando ao modelo. O branch grava o modelo **pedido** e manda os parâmetros como *pedidos* (`model.parameters`), com comentário no código.

E há um quarto defeito, mais sutil. O proxy **achata** system e histórico em um único prompt de `--print`. O Langfuse mostra a conversa como ChatML bonita (system, user, assistant), mas o modelo nunca viu esses papéis. **A UI mostra o que o app mandou, não o que o modelo leu.**

> Frase para o slide: *"Observabilidade não corrige medição. Se o proxy mente sobre tokens, o dashboard mente com gráficos mais bonitos."*

---

## 6. Infra: quanto custa hospedar o Langfuse

| Componente | Imagem fixada (verificada em 2026-10-21) | Mínimo documentado | `mem_limit` no compose |
|---|---|---|---|
| web | `langfuse/langfuse:4.66.0` | 2 CPU / 4 GiB | 2 GiB |
| worker | `langfuse/langfuse-worker:4.66.0` | 2 CPU / 4 GiB | 2 GiB |
| ClickHouse | `clickhouse/clickhouse-server:26.4.5.143` | 2 CPU / 8 GiB (16 recomendado) | 4 GiB |
| Postgres | `postgres:17.11` | 2 CPU / 4 GiB | 1 GiB |
| Redis | `redis:7.4.11` | 1 CPU / 1,5 GiB | 512 MiB |
| MinIO | `cgr.dev/chainguard/minio@sha256:32c504be…` (fixada por digest) | 2 CPU / 4 GiB | 1 GiB |
| **Total** | | **~25 GiB** pelas mínimas por componente; a página do Compose pede "≥ 4 cores / 16 GiB" | **~10,5 GiB** (dimensionamento de demo, abaixo do mínimo) |

- **Dimensione antes de subir.** O stack disputa memória com o app e o banco. Em uma VPS pequena que já roda o app, nem a configuração de demo cabe com folga; o caminho realista é outro host, e aí os traces cruzam a rede (use uma rede privada ou VPN entre os hosts, nunca a porta aberta na internet).
- **O compose oficial usa tags flutuantes** (`:4`, `:25.12`, `:7`, `:17`, MinIO sem tag). Tag flutuante produz divergência silenciosa entre ambientes, e o ClickHouse roda migração de schema no boot. Aqui tudo está fixado, as portas ficam em `127.0.0.1` (o oficial expõe o MinIO em `0.0.0.0:9090`) e a telemetria do fornecedor está desligada.
- **O `minio/minio` sumiu do Docker Hub.** A imagem gratuita da Chainguard só publica `latest`, então a única forma de fixar é por digest. É um sinal do custo de manutenção.
- **A rede é a armadilha clássica de container → host:** o container do app chega ao Langfuse via `host.docker.internal:3100`. Se o firewall do host filtra o tráfego vindo da bridge do Docker, os spans são descartados em silêncio, porque o BatchSpanProcessor dá timeout e o chat segue normal.
- **Backup:** são mais dois bancos (Postgres e ClickHouse) e um object store no plano de backup. O compose "não tem HA nem backup", diz a documentação.

---

## 7. LGPD

O chat público conversa com **terceiros**: recrutadores e visitantes, com nome, empresa, cargo e texto livre. Eles consentiram em falar com o bot, não em ter a conversa replicada em mais um sistema.

| Questão | `main` | `impl/langfuse` |
|---|---|---|
| Onde fica o dado | Postgres do app, no host | + ClickHouse, Postgres e MinIO do Langfuse (self-host) **ou** um operador no exterior (Cloud) |
| Langfuse Cloud | — | Regiões: **EU (Irlanda), US (Oregon), JP (Tóquio)**, HIPAA (Oregon). **Não há região na América do Sul.** É transferência internacional (LGPD arts. 33–36): exige base, cláusulas e DPA (`langfuse.com/dpa`, não revisado aqui) e atualização da política de privacidade. |
| Minimização | o `rag_audit` guarda tudo | `capture-content`: `NONE` (só métricas), `MASKED` (padrão) ou `FULL` (só DEV). **Para Cloud com tráfego real, só `NONE`.** |
| Máscara | não precisava (dado não saía) | `ContentMasker`, no cliente: e-mail, CPF, CNPJ, telefone, cartão e URL do LinkedIn. **Não pega "Visitor A, da Empresa X" em texto livre**, que é exatamente o par que identifica alguém. A máscara do lado do servidor é EE. |
| Identificadores | IDs numéricos no próprio banco | **Pseudônimos HMAC-SHA256** (`cs-…`, `v-…`, `u-…`, `t-…`). A chave fica só no app (art. 13 §4) e é ela que permite ao forget-me recalcular o pseudônimo. Rotacionar a chave deixa órfãos os traces antigos. |
| Retenção | `RagAuditPurgeScheduler` (90 d) | A retenção automática é **EE (self-host) ou Pro (Cloud)**. No OSS virou código: `LangfuseRetentionPurge`. |
| Esquecimento | `DELETE` na mesma transação | Também `DELETE` via API. É assíncrono (~15 min), sem confirmação e com rate limit. **Não está confirmado** que apaga os eventos brutos no MinIO (`events/`): falta regra de lifecycle no bucket. Datasets não são apagados por `userId`. |
| Telemetria do fornecedor | — | `TELEMETRY_ENABLED=false` no compose |

**Recomendação:** self-host com `MASKED` em DEV e `NONE` em PROD. Para PROD com conteúdo, só depois de revisar a política de privacidade e rodar a skill `data-exposure-review`.

---

## 8. Ganhos e perdas

### O que se ganha

- **A árvore de trace.** Um turno (retrieval, side-calls, guardrails, tentativa com falha, failover, resposta, avaliação) cabe em uma tela. No `main`, isso exige `rag_audit.trace` (jsonb), `llm_usage_event` por `turn_index` e o log do proxy.
- **Sessões e usuários sem SQL.** A conversa inteira de um visitante (pseudônimo) é um clique.
- **Versão de prompt.** O `prompt_hash` vira filtro, e o Prompt Management (versões, labels, vínculo prompt→generation) está à mão quando valer.
- **Scores e evals.** RAGAS como scores, a Spec 052 como dataset, experimentos lado a lado e, depois, LLM-as-judge gerenciado.
- **Custo por qualquer dimensão:** modelo, tipo, sessão, ambiente, release.
- **Menos código próprio.** Sai o dashboard de 900 linhas de React e 504 linhas de SQL, que eram manutenção sem diferencial de produto.
- **Instrumentação neutra.** São spans OTel com `gen_ai.*`: trocar o Langfuse por Phoenix, Grafana Tempo ou Datadog custa uma URL.

### O que se perde ou se arrisca

- **Infra:** seis containers e ≥16 GiB recomendados, em geral em um host a mais. Mais backup, mais upgrade (a v3 virou legada em 3 meses) e mais superfície de ataque.
- **Acoplamento:** os atributos `langfuse.*`, a API de scores e delete, os endpoints v2 e o header de ingestão mudam entre majors. A v4 quebrou toda a ingestão legada.
- **Auditoria "best-effort":** a exportação é assíncrona e descartável. O `rag_audit` era transacional com o resto do banco.
- **LGPD:** mais uma cópia de dado de terceiro. Na nuvem, transferência internacional. A máscara não anonimiza.
- **Recursos EE:** retenção, máscara no servidor, audit log e RBAC por projeto são pagos no self-host. O "MIT sem limites" vale para o core.
- **Ilusão de precisão:** a UI de custo é mais convincente que a estimativa por trás dela (ver §5).

---

## 9. Números do diff

`git diff --shortstat main...impl/langfuse`, sem contar este documento:

| Fatia | Arquivos | + | − |
|---|---|---|---|
| Java de produção (ai-chat, backend) + yml + `build.gradle.kts` | 54 | 1 797 | 2 230 |
| Testes | 19 | 600 | 705 |
| Frontend | 8 | 7 | 1 259 |
| Infra (compose Langfuse, DEV env) + tooling | 4 | 305 | 0 |
| Banner do branch (`AGENTS.md`, `CLAUDE.md`) | 2 | 2 | 2 |
| **Total** | **87** | **2 711** | **4 196** |

- **Removido** (código que existia só para *ver*): 19 arquivos Java, com 2 076 linhas (`LlmTelemetryRepository` 504, `LlmTelemetryService` 266, DTOs de telemetria 264, `RagAuditRecord` 191, `RagAuditService` 191, `TelemetryAdminController` 184, `RagAuditRepository` 142, `RagAuditPurgeScheduler` 133, `LlmUsageContext` 102, `RagAuditStats` 51, `RagAuditController` 48), mais `LlmUsageTrackingService` −74 e frontend 1 095 + 152 de i18n.
- **Adicionado:** 1 451 linhas Java em 20 arquivos novos. A porta neutra e o core (máscara, pseudônimo, tipos) somam ~370; o adaptador Langfuse, ~930; a ponte RagTrace/RAGAS, ~155. A instrumentação dos call sites (router, os três chat services e o `ManualProfileChatEngine`) soma ~+270/−70.
- **Saldo:** ~−500 linhas de Java e ~−1 250 de frontend. Em troca entram seis containers.
- **Testes:** 5 classes removidas, junto com o código que testavam (607 linhas). Entraram 5 classes novas (516 linhas, 18 testes), 2 adaptadas (`LlmUsageTrackingServiceTest`, `ForgetMeServiceTest`) e 4 receberam um spy no-op. Nos testes de contrato da Spec 053, `UsageTrackingContractTest` mudou uma asserção (as colunas de conversa ficam nulas, ver o topo) e os fixtures `RouterFixtures`/`ContractChat` só ganharam o novo construtor.

Para comparar com os irmãos: `impl/langchain4j` e `impl/spring-ai` **dobraram** o encanamento de IA (~2,5 mil → ~4,7 e ~5,1 mil linhas) para manter paridade byte a byte ([`docs/ai-frameworks/COMPARISON.md`](ai-frameworks/COMPARISON.md)). Este branch **encolhe** o código, porque troca uma *tela* e não um *comportamento*: não há payload de LLM para manter idêntico.

---

## Como verificamos

| Verificação | Resultado |
|---|---|
| `./gradlew :sboot:bootJar -x test` (sem sudo; o `:frontend:npmBuild` com `tsc` incluso) | ✅ jar `sboot-1.91.1.jar` (121,6 MB; 12 jars `io.opentelemetry` somam 1,2 MB; sem okhttp/kotlin) |
| `:ai-chat:test -PexcludeDocker` | ✅ 169 testes, 0 falhas (inclui os contratos da Spec 053). Novos: `ContentMaskerTest` (4), `PseudonymizerTest` (3), `LangfuseObservabilityTest` (6, exportador OTel em memória), `LangfuseConfigurationTest` (4, contexto Spring: desligado → no-op e sem SDK; ligado sem chave → não sobe), `LlmRouterServiceLangfuseTraceTest` (1, failover) |
| `:backend:test -PexcludeDocker` (pula as classes `@Tag("docker")`, isto é, Testcontainers) | ✅ 751 testes, 0 falhas, inclui `ChatServiceTest`, os fallbacks, `ManualProfileChatEngineTest`, `ForgetMeServiceTest` e os contratos de engine/chat/guardrail |
| `:sboot:test -PexcludeDocker` | ✅ 30 testes, 0 falhas |
| `docker compose config` do stack Langfuse (só parse; nada subiu) | ✅ |
| Tags das imagens (Docker Hub API e registry cgr.dev) | ✅ todas existiam quando o compose foi escrito (2026-10-21); não reverificadas depois |
| **Não rodado** | testes de integração com Testcontainers, E2E, deploy DEV, **Langfuse real**. Não há teste dedicado que confira os spans `rag.retrieve` e `guardrails.prompt` emitidos pelo `ManualProfileChatEngine`; o formato deles é o mesmo coberto por `LangfuseObservabilityTest`. Os endpoints `GET /api/public/v2/observations` (filtros e paginação para forget-me e retenção) e `POST /api/public/v2/datasets` saíram da documentação, não da prática: **a confirmar** contra uma instância v4. Também não foi testado se o healthcheck `mc ready` e o `entrypoint: sh` funcionam na imagem Chainguard do MinIO. |

---

## Como ligar (quando e se for o caso)

1. Escolher o host. Ao lado de um app em produção numa VPS pequena, o Langfuse não cabe com folga (§6).
2. `cd src/others/langfuse && cp .env.example .env`, trocar todos os `CHANGEME` (`openssl rand -hex 32`) e `docker compose -p langfuse up -d`.
3. Se o firewall do host filtra o tráfego das bridges do Docker, liberar a porta `:3100` para a rede do container do app.
4. No `.env` do DEV: `IM_LANGFUSE_ENABLED=true`, as chaves `IM_LANGFUSE_PUBLIC_KEY`/`SECRET_KEY` e `IM_LANGFUSE_PSEUDONYM_KEY` (≥ 32 caracteres, guardada como as outras master keys). `IM_LANGFUSE_CAPTURE_CONTENT=MASKED`.
5. Mudar a versão, buildar e subir **só o DEV**. Conferir na UI um turno do console de teste.
6. `python3 -I tooling/langfuse/push_052_dataset.py --apply` para publicar o dataset da Spec 052.
7. PROD só com `CAPTURE_CONTENT=NONE` até a revisão de privacidade, e só depois de um ciclo inteiro no DEV (regras 1 e 2 do CLAUDE.md).

---

## Para a palestra: takeaways e roteiro de slides

### Takeaways

1. **Telemetria de LLM feita à mão chega longe, mas a tela custa mais que a coleta.** Coletar no `main` são algumas centenas de linhas em torno de um único ponto de passagem. Para *ver*, foram ~2 mil linhas de SQL e 900 de React. O Langfuse substitui a tela, não a coleta.
2. **Separe o que o produto *aplica* do que você quer *observar*.** O ledger de tokens (BYOK, caps) fica no seu banco, transacional. Analytics, traces e scores podem ir para fora. Misturar os dois faz o orçamento depender de um dashboard.
3. **Observabilidade não corrige medição.** Atrás de um proxy que mente tokens e ignora parâmetros, o Langfuse mostra a *sua estimativa* com gráfico melhor. Rotule a base do custo (`cost_basis`) em todo lugar.
4. **OpenTelemetry é a jogada de baixo arrependimento.** Na v4, OTLP é o único caminho de ingestão de traces. Os spans com `gen_ai.*` funcionam em qualquer backend, e o fornecedor vira uma URL.
5. **"Open source" não é "de graça": olhe a infra e a lista EE.** São seis containers e 16 GiB recomendados. Retenção, máscara no servidor e audit log são pagos no self-host, e o que é obrigação legal (retenção, esquecimento) volta como código seu.
6. **Dado de terceiro muda a conta.** Visitantes não consentiram com um SaaS no exterior. Pseudônimo com chave sua, máscara no cliente, `NONE` em produção e o payload exato para replay **fora** da ferramenta de observabilidade.

### Roteiro de slides (11)

1. **Gancho:** "Quanto custou essa pergunta?" Um turno real (sintético) com retrieval, failover e resposta.
2. **Como é hoje:** o diagrama do §1 (5 tabelas, 1 router, 1 thread-local, 1 dashboard caseiro).
3. **O que dói no manual:** 504 linhas de SQL, 900 de React, um jsonb que ninguém lê e três lugares para cruzar.
4. **A troca:** um ponto de passagem (`LlmRouterService.invoke`) vira generation, o turno vira trace e o resto aninha sozinho (código do §2.1).
5. **Demo ou screenshot:** a árvore do Langfuse com o failover codex → openai em vermelho e amarelo e os scores RAGAS no trace.
6. **O que *não* migrou e por quê:** a tabela do §3 (enforcement, replay, alerta).
7. **A pegadinha do proxy:** tokens zerados, `max_tokens` ignorado, ChatML que o modelo nunca viu. "Observabilidade não corrige medição."
8. **A conta da infra:** a tabela do §6 contra a máquina que roda o app.
9. **LGPD:** Cloud sem região na América do Sul, máscara que não pega "nome + empresa", pseudônimo HMAC, retenção que vira código.
10. **Números:** −2,1 mil linhas Java / −1,25 mil frontend / +1,45 mil (930 de adaptador) / +6 containers. Comparação com os branches de framework, que *dobraram* o código.
11. **Recomendação:** OTel no código hoje (custa pouco e é neutro), o Langfuse quando houver host e quando o tráfego justificar a tela, e o ledger e o replay sempre em casa.
