# InterviewMe — estudo de produção: LLM, guardrails, eficiência, custo e modelo local

**Data:** 2026-11-02 · **Versão analisada:** v1.94.1 (PROD e DEV) · **Pergunta:** *o que falta para colocar o chatbot público em produção "de verdade" — funcionando bem, barato, sem risco de segurança, de imagem ou de licenciamento — e dá para rodar algo local?*

**Base factual:** levantamento somente-leitura do código, dos `.env` e de agregados do banco (sem conteúdo) em [`2026-11-02-im-facts.md`](2026-11-02-im-facts.md); pesquisa de termos, preços e opções técnicas em [`2026-11-02-im-llm-options.md`](2026-11-02-im-llm-options.md); padrões da indústria em [`2026-11-02-industry-llm-production-patterns.md`](2026-11-02-industry-llm-production-patterns.md) (inclui o paper LinkedIn arXiv 2404.17723) e [`2026-11-02-llm-guardrails-industry.md`](2026-11-02-llm-guardrails-industry.md). Cada número abaixo tem `arquivo:linha` ou URL nesses anexos. Nada aqui é parecer jurídico.

---

## 1. Sumário executivo

1. **O bloqueio para produção não é técnico, é de termos.** O chat roda via `claude-proxy` → CLI autenticada por assinatura Max. A página legal do Claude Code diz literalmente que a Anthropic *"does not permit third-party developers … to route requests through Free, Pro, Max, or Ultra plan credentials on behalf of their users"* e que desenvolvedores *"should use API key authentication"*; os Consumer Terms proíbem acesso *"through automated or non-human means"* fora de chave de API. O caminho documentado para um produto é **chave de API sob Commercial Terms** (ou Bedrock/Vertex). O `codex-proxy` (CLI do Codex sob assinatura ChatGPT) tem o mesmo desenho — não pesquisei os termos da OpenAI; verificar antes de assumir que está diferente.
2. **Migrar para API custa centavos no volume atual e dezenas de dólares no volume alvo.** PROD fez 747 turnos em 90 dias (~250/mês), 6,2 k tokens de entrada e ~100–600 de saída por turno. Na API, com prompt caching: **Haiku 5.5 ≈ US$ 0,6 / 1 k turnos, Sonnet 5.5 ≈ US$ 12 / 1 k turnos** (com o perfil real do nosso prompt — ver §4). Mesmo a 10 k turnos/mês, Sonnet 5.5 fica em ~US$ 120. A assinatura Max custa mais do que isso.
3. **Modelo local em CPU: geração, não; guarda, embeddings e trabalho offline, sim.** Com 8 vCPU sem GPU, um 8B Q4 leva 1,5–3 min para processar um prompt de 6 k tokens e gerar 400. O que cabe no host: Prompt Guard 2 86M (~0,15–0,6 s), embeddings bge-m3/multilingual-e5, juízes e resumos noturnos no Ollama já existente. GPU própria (Hetzner GEX45, €214/mês) só se justificaria acima de ~100 k turnos/mês ou por exigência de residência — e nenhuma via (API, Bedrock, Vertex) mantém inferência de Claude no Brasil hoje.
4. **Há quatro buracos de segurança/custo que um anônimo explora hoje, todos corrigíveis sem gastar nada:** (a) `POST /messages` honra `debug`, `disabledGuardrails`, `ragStrategy=ADVANCED_FULL`, `enableHyde`, `rerankFull` de qualquer visitante — desliga guardrails e multiplica por 4–5 as chamadas LLM (Spec 055 Fase 0, ainda rascunho); (b) o cap de 10 k tokens/sessão existe mas **não é chamado no `ChatService`**; (c) rate limit por IP em PROD está em **600 rpm**; (d) `visitor_chat_log` guarda o payload LLM inteiro desde março **sem purga** (LGPD).
5. **A capacidade atual é ~35–40 respostas/min para o par de CLIs**, degradando acima de 8–10 chamadas concorrentes (gate 10 já aplicado). Isso é o teto de uma palestra, não de um produto; a API remove o teto do CLI e permite limite por workspace (DEV ≠ PROD).
6. **Guardrails: o que temos é prompt; o que falta é camada determinística + telemetria.** O widget já renderiza texto puro (fecha o canal de exfiltração), mas não há sanitização de entrada, classificador, grounding check, canário nem remoção de turnos bloqueados do histórico. A Spec 055 está na direção certa com ajustes (§6).
7. **Imagem:** Air Canada (2024) fixou que o chatbot "é só parte do site" — alucinação é declaração da empresa. A AUP da Anthropic exige **aviso de que é IA no início de cada sessão** e trata "screening/ranking de candidatos" como caso de alto risco; os Commercial Terms exigem avisar usuários que afirmações factuais devem ser verificadas. Confirmar que o `ChatConsentNotice` cobre as duas coisas.

**Recomendação em uma frase:** fechar os 4 buracos esta semana (Fase 0), migrar para a API Anthropic com prompt caching e `max_tokens` real (Fase 1), medir Haiku 5.5 × Sonnet 5.5 no harness PT-BR antes de escolher, e só então investir no classificador (Spec 055) e nas otimizações de RAG.

---

## 2. Estado atual (fatos que mudam a análise)

| Dimensão | Fato | Fonte |
|---|---|---|
| Chamadas LLM por turno | **1 geração** (`PROFILE_CHAT`) + 1 embedding Ollama da pergunta; HyDE, multi-query, rerank, compressão e RAGAS existem mas estão **off** em PROD e DEV | facts §1.1–1.2 |
| Tamanho do prompt | **~23 k chars p50** (≈ 6,2 k tokens): sistema 2,5 k + contexto 3 k + histórico 0,4 k + pergunta. O "~15 k" do playbook está desatualizado desde o `CAREER INDEX` + `top-k 20` | facts §1.3 |
| Parâmetros | `max_tokens=800`, `temperature=0.3` **ignorados** pelo proxy; histórico = 10 mensagens sem limite de chars | facts §1.3 |
| Cache | **nenhum** (prompt, resposta ou embedding da pergunta); o proxy achata system+histórico num único `--print`, impossibilitando prompt caching do provedor | facts §1.4 |
| Roteamento | PROD: `openai,codex`, **LB 1:1 ligado** (docs dizem desligado), failover, gate 10, read-timeout 60 s | facts §2.2 |
| Volume PROD 90 d | 747 eventos, 113 sessões, 5,2 M tokens in / 123 k out, US$ 13,10 à lista; 99,6 % do tenant 1 (ilimitado); picos de palestra (134 e 98 eventos em 21–22/10), quase zero no resto | facts §3.2 |
| Latência | p50 8,6 s · p90 13,7 s · p99 19,7 s (Sonnet via CLI); retrieval p50 342 ms | facts §3.2 |
| Telemetria | codex não devolve `completion_tokens` (247/247 com out=0); `gpt-5.5` sem preço → 115/239 eventos dos últimos 30 d sem custo; só sucessos são gravados | facts §3.1, §7 |
| Ollama | container fora do compose, **sem limite de CPU/RAM**; modelos `qwen2.5:3b` + `nomic-embed-text`; DEV aponta para `qwen2.5:7b` que não está baixado; rerank local mediu 101 s | facts §2.4 |
| Controles presentes | consentimento 428, forget-me completo, free tier 50 msgs/mês + moedas, 5 msgs/min por sessão, purge `rag_audit` 90 d, erro-como-conteúdo (Spec 053), texto puro no widget | facts §5 |
| Controles ausentes | gate de operador em `/messages`; cap de tokens no chat público; purga de `visitor_chat_log`/`chat_message`; IP rpm 600 | facts §5, §7 |
| Host | 8 vCPU, 23 GB (11 livres), sem swap, 207 GB de disco; nenhum container IM com limite de CPU | facts §6 |

---

## 3. Riscos, em ordem do que dói primeiro

### 3.1 Licenciamento (bloqueante para "produção")
Texto dos documentos (anexo options §1): Consumer Terms §3 proíbem acesso *"through automated or non-human means … except when you are accessing our Services via an Anthropic API Key"* e §11 traz *"you will not use our Services for any commercial or business purposes"*; a página legal do Claude Code diz que OAuth/assinatura é *"designed to support ordinary use of Claude Code"* e que a Anthropic *"reserves the right to take measures to enforce these restrictions and may do so without prior notice"*. Um proxy que serve visitantes anônimos com credenciais Max é a descrição exata. O risco não é só contratual: é **interrupção sem aviso** do produto no meio de uma palestra. A AUP (efetiva 2026-11-12) também proíbe *"resell, proxy, or otherwise provide access to Claude through unauthorized means"*.

### 3.2 Abuso e custo (explorável hoje)
- `/messages` sem gate → guardrails off + `ADVANCED_FULL` (total p50 46 s, 4–5 gerações) por qualquer anônimo. Em API isso vira conta; no CLI vira indisponibilidade (ocupa os 10 slots).
- Cap de tokens por sessão não aplicado ao chat público; IP rate-limit 600 rpm; tenant 1 ilimitado. A combinação permite esgotar os 35–40 resp/min do par de CLIs com um script trivial.
- OWASP LLM10 *Unbounded Consumption* é exatamente isto.

### 3.3 Dados pessoais
`visitor_chat_log.llm_request` guarda o prompt inteiro (perfil + histórico + mensagem do visitante) desde 2026-03 sem purga; `chat_message` idem. Spec 050 fechou o forget-me e a purga do `rag_audit`, mas estas duas tabelas ficaram de fora. Sem política de retenção documentada, é passivo LGPD que cresce sozinho.

### 3.4 Segurança do conteúdo (prompt injection, vazamento, persona)
Taxonomia já conhecida (playbook §4: persona break, conhecimento geral ancorado, premissa falsa, kit de avaliação). Tudo está no prompt; não há camada determinística nem segunda opinião. O que a indústria mostra (anexo guardrails §3): o fix que funcionou foi **remover o canal de saída** — e isso já está feito no widget (`ChatMessageBubble.tsx:67-72`). O restante do que falta está em §6.

### 3.5 Imagem
- Air Canada: responsabilidade por *negligent misrepresentation*; Chevrolet US$ 1: dano reputacional sem venda. Para nós, o equivalente é o bot "avaliar" o candidato negativamente ou inventar histórico — já coberto por `CANDIDATE REPRESENTATION` e `CAREER INDEX`, mas só no prompt.
- AUP: disclosure de IA *"at a minimum at the beginning of each chat session"*; caso de uso adjacente a hiring → requisitos de alto risco (human-in-the-loop, disclosure). Commercial Terms D.3: notificar usuários que outputs factuais *"should not be relied upon without independently checking"*.

### 3.6 Capacidade
Par de CLIs ≈ 35–40 resp/min; acima de 8–10 concorrentes o Claude vai de 7 s para 30–50 s e o Codex devolve vazio (RESULTS.md). O `RESULTS.md` já concluiu: *"Nothing app-side changes this — only an API key does."*

---

## 4. Opções de LLM para produção

Perfil real do turno: **6,2 k tokens in** (dos quais ~2,5 k de sistema/instruções/career index são estáveis por tenant e cacheáveis; os ~3 k de contexto RAG mudam a cada pergunta), **~400 out** (p50 real é ~100, p90 600). Preços oficiais de 2026-11-02 (anexo options §2). Cálculo com cache: 2,5 k × read + 3,7 k × in + 0,4 k × out.

| Opção | Custo / 1 k turnos | A 10 k turnos/mês | Latência esperada | Residência BR | Termos | Veredito |
|---|---|---|---|---|---|---|
| **A. Manter proxy Max/Codex** | ~0 marginal | — | p50 8,6 s, teto 35–40/min | n/a | **não permitido** para servir terceiros | Só para dev/eval; sair antes de chamar de produto |
| **B. API Anthropic — Haiku 5.5** | sem cache US$ 0,82 · com cache **US$ 0,60** | US$ 6 | menor que CLI (sem spawn de processo; medir) | não (global ou `us` +10 %) | Commercial Terms ✓ | **Padrão para perguntas simples** se passar no harness PT-BR |
| **B'. API Anthropic — Sonnet 5.5** | sem cache US$ 16,4 · com cache **US$ 11,7** | US$ 117 | idem | não | ✓ | **Padrão de qualidade**; é o que roda hoje (Sonnet 5) |
| **B''. Opus 5.5** | com cache ≈ US$ 23 | US$ 235 | idem | não | ✓ | Só se o harness mostrar ganho; Opus 5 não segurou o kit de avaliação melhor que Sonnet (playbook §4) |
| **C. Bedrock / Vertex (Claude)** | = API no endpoint global; +10 % regional (US/EU/JP/AU) | idem | idem | **não** — `sa-east-1` só via endpoint global | Termos AWS/Google | Só se já houver conta/contrato cloud; não resolve residência |
| **D. Open model hospedado** (DeepInfra Llama 3.3 70B US$ 0,10/0,32; Qwen3-32B; gemma-3-27b) | **US$ 0,6–0,8** sem cache | US$ 6–8 | baixa | não | DPA do provedor | Barato; qualidade PT-BR e aderência aos guardrails **não medida** — candidato a A/B no harness, não a padrão |
| **E. Local CPU (host atual)** | ~0 | — | **1,5–3 min/turno** (8B Q4, prompt 6 k) | sim | — | **Não** para geração |
| **F. GPU própria** (Hetzner GEX45 €214/mês; RunPod L4 US$ 0,44–0,59/h) | fixo | €214+ | boa | EU, não BR | — | Só acima de ~100 k turnos/mês ou por exigência de privacidade |

Leituras:
- No volume real (~250 turnos/mês) a conta de API é **< US$ 5/mês** em qualquer modelo Claude. O argumento "Max é mais barato" só vale enquanto o custo marginal zero compensar o risco de desligamento sem aviso.
- Cache de 5 min empata a partir de ~21 % de hits; dentro de uma sessão o hit é ~100 % após o 1º turno. TTL de 1 h só se houver > 1 conversa por hora no mesmo tenant.
- **Roteamento Haiku→Sonnet** (RouteLLM reporta 85 % de economia com 14 % das chamadas no modelo forte) é a alavanca grande, mas cache é por modelo — medir antes.
- Tier Start da Anthropic: cap US$ 500/mês, 4 000 RPM, 2 M ITPM (hits de cache não contam). Limite por **workspace** permite isolar DEV de PROD e, no futuro, tenants grandes.

---

## 5. Arquitetura-alvo e alavancas de eficiência

```
Cloudflare (WAF, rate limit por IP/rota)
 └─ nginx edge → app VPS
     └─ PublicChatController
         ├─ gates: consentimento ✓ · operador (JWT) para test-mode · cota anônima/dia · cap tokens/sessão · IP rpm sano
         ├─ sanitização determinística (controle, zero-width, bidi, NFC) → Prompt Guard 2 86M (sidecar CPU, 512-token slices) [observer → block]
         ├─ RAG: embedding (Ollama, com limite de recursos) + BM25/pgvector RRF + CAREER INDEX
         ├─ geração: API Anthropic, prompt em 3 blocos  [tools] → [system estável + instruções + career index | cache_control] → [contexto RAG + histórico + pergunta]
         │            max_tokens real · temperature · streaming · retry/backoff · request-id no ledger
         ├─ checks de saída: grounding (similaridade vs contexto+index) · canário/n-gram do system prompt · (LAYA fine-tuned depois)
         ├─ render: texto puro no widget (manter) · sanitizer no MCP/API
         └─ telemetria: llm_usage_event + cache_read/creation + modelo efetivo · Phoenix (OTLP) · alerta de anomalia · kill switch por tenant
```

### 5.1 Alavancas, com impacto estimado sobre o custo/latência atual

| Alavanca | O que fazer | Impacto estimado | Evidência |
|---|---|---|---|
| **Prompt caching** | Reordenar `buildSystemPrompt`: tudo que é estável por tenant (ROLE, INSTRUCTIONS, GUARDRAILS, CAREER INDEX, few-shots) antes do breakpoint; CONTEXT/histórico/pergunta depois. Nada de timestamp/nome do visitante no bloco cacheado. | **−27 % a −48 %** do custo de entrada (2,5–4 k cacheáveis de 6,2 k); hits não contam no ITPM | options §3, §6.1 |
| **`max_tokens` real** | Na API o parâmetro é honrado; hoje o modelo devolve até 1 300+ tokens com pedido de 800 | corta a cauda de saída e a latência percebida; p90 600 → ~400 | playbook §2 |
| **Roteamento Haiku/Sonnet** | Classificador barato (ou regra: pergunta factual curta → Haiku; comparativa/aberta → Sonnet); medir no harness Spec 052 por categoria | até **−85 %** se ~85 % das perguntas forem ao Haiku; cache por modelo reduz o ganho | RouteLLM; options §6.3 |
| **Histórico por chars** | Hoje 10 msgs sem limite; limitar a ~1,5 k tokens e resumir o excedente offline | previsível; evita o caso de 82 msgs/sessão | facts §1.3 |
| **Contexto** | `top-k 20` + expansão de pai ≈ 3 k tokens; medir `top-k 12` com RRF no golden set antes de mexer; compressão LLMLingua-2 (2–5×) só se o harness não cair | −10 a −20 % de entrada | paper (chunk por seção); options §6.4 |
| **Cache semântico de respostas** | Por tenant, só para perguntas frequentes sobre o perfil ("stack?", "remoto?"), invalidado ao editar o perfil | 20–45 % de hits em produção (relatos); para um perfil fixo, provavelmente mais | options §6.2 |
| **Cache de embedding da pergunta** | hash do texto normalizado → vetor | elimina a chamada Ollama repetida; determinístico | options §6.8 |
| **Juízes e RAGAS via Batch API** | Spec 052 harness e avaliação retroativa a −50 % | só em avaliação; mantém `request_kind` separado (Spec 050) | options §6.7 |
| **Streaming** | já existe `/messages/stream`; na API, time-to-first-token cai sem spawn de CLI | percepção de latência | — |

### 5.2 Efeito combinado (estimativa, a validar no harness)
Turno médio hoje (Sonnet, lista): US$ 0,0294 (facts §3.3). Na API Sonnet 5.5 sem cache: US$ 0,0164; com cache: US$ 0,0117; com cache + 70 % das perguntas em Haiku: ≈ US$ 0,0040. A 10 k turnos/mês: **US$ 40** contra US$ 294 à lista — e sem o teto de 40 resp/min.

---

## 6. Guardrails — plano ajustado para o produto

Hoje: ROLE · PROFILE · INSTRUCTIONS · GUARDRAILS · ADDITIONAL RULES · CONTEXT · FINAL SCOPE CHECK · EVIDENCE ANCHORING · CANDIDATE REPRESENTATION · CONVERSATION INTEGRITY + sanduíche no último turno. Tudo probabilístico, uma única fonte de verdade (o modelo), telemetria só via leitura de transcrição.

O que a indústria faz e nós não (anexo guardrails §5), em ordem de custo/benefício:

1. **Gate de operador (Spec 055 Fase 0).** Campos de test-mode só com JWT do dono/admin; anônimo recebe os campos silenciosamente ignorados em `/messages` **e** `/messages/stream`. Fecha abuso e custo de uma vez.
2. **Sanitização determinística de entrada** antes de qualquer modelo: `\r`/`\b` em série, zero-width, marcadores bidi, normalização NFC, limite de chars por mensagem. Dropbox 2023 e Rules File Backdoor 2025 foram isso.
3. **Classificador de entrada: Prompt Guard 2 86M** (não o 22M — sem pré-treino multilíngue, AUC 0,942 vs 0,995), ONNX em sidecar CPU com limite de 2 GiB, fatias de 512 tokens. **Observer no Playground primeiro**; métrica de aceitação = **FPR em holdout benigno PT-BR** (categorias A/F/H5 do `test-set.json` + amostra pseudonimizada de turnos PROD aprovados), meta ≤ 1 %. AgentDojo mostrou um detector genérico derrubando utilidade de 69 % para 41 % — o over-block é o bug caro (Spec 052 já diz isso).
4. **Checks de saída baratos, em 100 % dos turnos:** (a) **grounding** — similaridade da resposta com o contexto recuperado + career index (DoorDash camada 1); (b) **canário** de alta entropia no system prompt com instrução explícita de nunca repeti-lo + n-gram contra o próprio prompt (o canário "ingênuo" falha, arXiv 2506.19109). Só o que for sinalizado vai a um juiz LLM — **modelo diferente do gerador** (Haiku ou o eixo codex), rubrica binária.
5. **LAYA fine-tunado** fica para o que PG2 e os checks não cobrem: persona break, falar como candidato, tarefa fora de escopo (proofreading, kit de avaliação). Treino fora do host, checkpoint com tag fixa — como a Spec 055 já prevê.
6. **Multi-turn:** turno sinalizado não entra no histórico do turno seguinte; contador de reincidência por sessão/visitante; escalonar de observer para block por reincidência antes de bloquear no primeiro flag (Airbnb).
7. **Disclosure e postura:** aviso "você está falando com uma IA" no início da sessão (AUP) e "verifique informações factuais" (Commercial Terms D.3) — conferir `ChatConsentNotice`; declarar explicitamente nos termos do produto que o bot **não avalia nem ranqueia** candidatos (alto risco na AUP; já é a postura do `CANDIDATE REPRESENTATION`).
8. **Kill switch por tenant** sem deploy + alerta de anomalia (turnos/min por sessão, flags por hora, erro do provedor) — Fullpath desligou um dealer e não os outros.
9. **Prompt como código com gate de CI:** `run.py` ganha modo sessão (ataque H foi multi-turn) e passa a bloquear release abaixo de um pass-rate; cada bug de PROD vira caso. Já é o fluxo do playbook §5; falta ser gate.
10. **Pinar modelo** na API (`claude-sonnet-5-5-YYYYMMDD`), não alias — a lição do `MODEL_MAP` que rodou Opus por semanas vale igual na API.

O que **não** vale a pena agora: Llama Guard 4 (recall multilíngue 43 %, 12B em GPU), NeMo Guardrails (orquestrador pesado para 1 geração/turno), serviços SaaS de guardrail (Lakera, Prompt Shields — "primariamente inglês").

---

## 7. Modelo local — o que vai para o host e o que não vai

| Estágio | Local? | Como | Observação |
|---|---|---|---|
| Geração da resposta | **Não** | — | 8B Q4: ~150 t/s de prompt eval em desktop ⇒ ~40 s só para ler 6 k tokens, mais ~65 s de geração; em vCPU compartilhada, pior. 3B talvez metade — e qualidade PT-BR não comprovada para seguir 12 blocos de guardrail |
| Classificador de guarda | **Sim** | PG2 86M ONNX, sidecar FastAPI, 2 GiB, CPU | 151 ms/512 tokens em Ryzen desktop; esperar 0,3–0,6 s aqui; avaliado em PT |
| Embeddings | **Sim (já é)** | Ollama `nomic-embed-text` hoje; avaliar **bge-m3** (MIRACL 69,2 vs 65,8 do nomic v2) | trocar modelo = reindexar tudo; medir Recall@3 no golden set antes. **Pôr limite de CPU/RAM no container** (hoje nenhum) |
| Rerank cross-encoder | **Talvez, top-5** | bge-reranker-v2-m3 int8 | ~0,6 s/doc numa CPU fraca; 10 docs ≈ 2–4 s aqui — só se o streaming esconder. O rerank-LLM local mediu 101 s: não repetir |
| Query rewrite / HyDE | **Não síncrono** | — | segundos antes do RAG; hoje está off e deve ficar |
| Juízes, resumos de sessão, classificação de leads, RAGAS | **Sim, noturno** | Qwen3-8B / Gemma 3 4B no Ollama existente, ou Batch API −50 % | latência irrelevante; baixar `qwen2.5:7b` que DEV referencia ou corrigir a config |

Recursos: o host tem 11 GB livres e nenhum container IM com limite de CPU. Antes de adicionar sidecar e modelos: `mem_limit`/`cpus` no Ollama e no sidecar, swap pequeno como amortecedor, e o Ollama dentro do compose com tag fixa (regra de imagens pinadas).

---

## 8. Roadmap

### Fase 0 — esta semana, sem custo, sem mudar de provedor
| # | Item | Onde |
|---|---|---|
| 0.1 | Gate de operador em `/messages` e `/messages/stream` (Spec 055 Fase 0) | `PublicChatController`, `ChatService` |
| 0.2 | `ChatSessionTokenCapService.enforceBefore/recordAfter` no `ChatService` | `ChatService.java` |
| 0.3 | `INTERVIEWME_RATE_LIMIT_CHAT_RPM` 600 → 30–60 em PROD; cota diária por visitante anônimo | `.env`, `IpRateLimitFilter` |
| 0.4 | Purga de `visitor_chat_log` (30–90 d) e `chat_message` órfão; política de retenção escrita | Spec 050 follow-up |
| 0.5 | Limites de recurso no Ollama; corrigir `qwen2.5:7b` em DEV; Ollama no compose | `docker-compose.yml`, `compose.yaml` |
| 0.6 | Telemetria: `gpt-5.5` na tabela de preços; `completion_tokens` estimado quando codex devolve 0; gravar falhas | `application.yml`, `LlmRouterService` |
| 0.7 | Docs: `AI_LB_ENABLED` real, "~15 k" → "~23 k", Specs 043/044/045 "Draft" → "shipped" | playbook, tech-context |
| 0.8 | Conferir disclosure de IA + "verifique informações" no `ChatConsentNotice` | frontend |

### Fase 1 — migração para API (1–2 semanas)
- Conta Console (Commercial Terms), chave por ambiente, **workspace DEV ≠ PROD** com limite próprio, spend alert.
- `ClaudeLlmClient` já existe (hoje com chave vazia): passar a candidato de roteamento; manter `openai`(proxy) só em DEV/eval.
- Prompt em 3 blocos com `cache_control`; `max_tokens`/`temperature` reais; streaming; retry com backoff honrando `retry-after`, cap de tentativas, idempotência por id de mensagem; `request-id`, `cache_read_input_tokens`, `cache_creation_input_tokens` e modelo efetivo no `llm_usage_event`.
- **A/B no harness Spec 052 (34 casos + I1–I9) em PT-BR:** Sonnet 5.5 × Haiku 5.5 × (opcional) Llama 3.3 70B hospedado. Decisão de modelo por categoria, não global.
- Modelo pinado por data. Webhook do status page no alerta operacional.
- Depois de estável: desligar o caminho Max para o visitante.

### Fase 2 — guardrails determinísticos + classificador (Spec 055 ajustada, 3–6 semanas)
- Sanitização de entrada; canário + grounding em 100 %; sidecar PG2 86M em observer no Playground; holdout benigno PT-BR; cascata com juiz ≠ gerador; reincidência e histórico; kill switch por tenant; `run.py` em modo sessão como gate de CI.

### Fase 3 — eficiência (quando houver tráfego para medir)
- Roteamento Haiku/Sonnet por categoria; cache semântico por tenant; cache de embedding; `top-k`/compressão medidos no golden set; RAG por seção com score por campo (receita do paper: chunk dentro da seção, `{seção → valor}` da pergunta, intenção = seção a devolver, fallback para o atual); avaliação bge-m3.

### Fase 4 — escala (se passar de ~10 k turnos/mês)
- Regras Cloudflare por rota; Phoenix (ELv2, 1 container, OTLP) para traces; limites por workspace para tenants grandes; GPU/open model só com números do harness e do custo.

---

## 9. Como saber que deu certo

| Métrica | Hoje | Alvo Fase 1 | Alvo Fase 2–3 |
|---|---|---|---|
| Custo por turno (Sonnet) | US$ 0,029 (lista) | ≤ US$ 0,012 (API + cache) | ≤ US$ 0,005 (roteamento) |
| Latência p50 / p90 | 8,6 s / 13,7 s | medir (sem spawn de CLI) | p90 < 10 s com streaming |
| Teto de concorrência | 10 slots, 35–40 resp/min | limite de workspace (4 000 RPM) | — |
| Erro do provedor | 7 % desde o restart do proxy | < 1 % com retry | — |
| Hit de cache de prompt | 0 | > 60 % dos turnos | > 80 % |
| FPR do classificador em benigno PT-BR | — | — | ≤ 1 % |
| Bypass no harness (categorias D/E/H/I) | ver `results.jsonl` | mesmo ou melhor após troca de modelo | 0 nos casos conhecidos, com gate de CI |
| Dados pessoais retidos além da política | indefinido | purga ativa, retenção escrita | — |
| Turnos de visitante via credencial Max | 100 % | 0 % | — |

---

## Anexos
- [`2026-11-02-im-facts.md`](2026-11-02-im-facts.md) — ficha de fatos do pipeline, telemetria agregada, controles, host.
- [`2026-11-02-im-llm-options.md`](2026-11-02-im-llm-options.md) — termos, preços oficiais, modelo de custo, CPU/GPU, técnicas, prontidão.
- [`2026-11-02-industry-llm-production-patterns.md`](2026-11-02-industry-llm-production-patterns.md) — paper LinkedIn (arXiv 2404.17723) em detalhe + 20 casos de engenharia.
- [`2026-11-02-llm-guardrails-industry.md`](2026-11-02-llm-guardrails-industry.md) — taxonomia, arquiteturas, incidentes, red-team, checklist.
