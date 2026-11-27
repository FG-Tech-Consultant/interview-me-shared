# Interview Me — opções de LLM para ir a produção: termos, custo, eficiência, modelos locais

*Pesquisa feita em 2026-11-02. Todas as páginas citadas foram abertas nessa data; "(visto 2026-11-02)" vale para toda URL abaixo salvo indicação contrária. Valores em USD salvo indicação. Nada aqui é parecer jurídico — a seção 1 apenas transcreve as cláusulas.*

**Contexto assumido (não pesquisado):** SaaS pequeno, chatbot RAG público para recrutadores sobre a carreira de um candidato, PT-BR + EN, Spring Boot + LangChain4j + pgvector, num único VPS de 8 vCPU / 23 GiB (≈11 GiB livres), sem GPU, Ubuntu + Docker, já com um container Ollama. Hoje o LLM é alcançado por um proxy local que chama a CLI do Claude sob assinatura **Claude Max** (não API). Tráfego: dezenas a poucas centenas de turnos/dia.

---

## 1. Termos de uso — o que os documentos da Anthropic dizem, literalmente

### 1.1 Consumer Terms of Service (cobrem Free/Pro/Max)
Fonte: https://www.anthropic.com/legal/consumer-terms — "Effective Oct 8, 2025" (visto 2026-11-02).

- Escopo: os Serviços são *"Claude.ai, Claude Pro, and other products and services that we may offer for individuals, along with any associated apps, software, and websites (together, our 'Services')."* Nota logo abaixo: *"Our Commercial Terms of Service govern your use of any Anthropic API key, the Anthropic Console, or any other Anthropic offerings that reference the Commercial Terms of Service."*
- Conta/credenciais (§2): *"You may not share your Account login information, Anthropic API key, or Account credentials with anyone else"* … *"or make your Account available to anyone else."*
- Usos proibidos (§3): *"You may not access or use, or help another person to access or use, our Services in the following ways:"* — item 2: *"To develop any products or services that compete with our Services"* … *"or resell the Services."*; item 7: *"Except when you are accessing our Services via an Anthropic API Key or where we otherwise explicitly permit it"* … *"to access the Services through automated or non-human means, whether through a bot, script, or otherwise"*; parágrafo final: proibição de *"bypassing any of our systems or protective measures"*.
- §11, sob o título **"Non-commercial use only."**: *"You agree that you will not use our Services for any commercial or business purposes"* (a frase continua limitando a responsabilidade da Anthropic por lucro cessante etc.). O título da seção é "Disclaimer of warranties, limitations of liability, and indemnity"; o texto aplica-se a "our Services" em geral. §2 ("Evaluation and Additional Services") também diz: *"Use of our Services for evaluation purposes are for your personal, non-commercial use only."*
- A palavra "Max" não aparece; §6 fala em *"Claude Pro and other subscription services we may make available to individuals."*

### 1.2 Página "Legal and compliance" do Claude Code (a declaração mais direta)
Fonte: https://code.claude.com/docs/en/legal-and-compliance (visto 2026-11-02).

- Licença: *"Commercial Terms of Service - for Team, Enterprise, and Claude API users"*; *"Consumer Terms of Service - for Free, Pro, Max, and Ultra users"*.
- *"Advertised usage limits for Pro, Max, and Ultra plans assume ordinary, individual usage of Claude Code and the Agent SDK."*
- Seção **"Authentication and credential use"**, verbatim:
  > "**OAuth authentication** is intended exclusively for purchasers of Claude Free, Pro, Max, Ultra, Team, and Enterprise subscription plans and is designed to support ordinary use of Claude Code and other native Anthropic applications."
  > "**Developers** building products or services that interact with Claude's capabilities, including those using the Agent SDK, should use API key authentication through Claude Console or a supported cloud provider. Anthropic does not permit third-party developers to offer Claude.ai login into their own applications, or to route requests through Free, Pro, Max, or Ultra plan credentials on behalf of their users. Moreover, developers may not collect, store, or intermediate Claude.ai credentials or session tokens — sign-in to a Claude account must complete through Anthropic's own flow."
  > "Anthropic reserves the right to take measures to enforce these restrictions and may do so without prior notice."
- Sobre embutir o Claude Code em produtos: *"Customers may not pay for, resell, or intermediate Claude usage on their end users' behalf. Each end user must authenticate with their own Anthropic API key, Claude subscription plan credentials, or 3P inference provider credential…"*
- Cobertura secundária da mudança (jan–fev/2026): https://alternativeto.net/news/2026/2/anthropic-officially-bans-using-subscription-authentication-for-third-party-claude-use , https://winbuzzer.com/2026/02/19/anthropic-bans-claude-subscription-oauth-in-third-party-apps-xcxwbn/ (vistos 2026-11-02; fontes secundárias).

**Mapeamento factual para o setup atual:** um proxy que recebe requisições do app e as executa via CLI autenticada por assinatura Max, servindo visitantes anônimos, é "route requests through … Max … plan credentials on behalf of their users" e "access … through automated or non-human means" fora de "an Anthropic API Key". O texto não prevê exceção por volume baixo.

### 1.3 Usage Policy (AUP)
Fonte: https://www.anthropic.com/legal/aup — efetiva "Nov 12, 2026" segundo a página (visto 2026-11-02).

- *"Resell, proxy, or otherwise provide access to Claude through unauthorized means"* (proibido).
- Chatbots voltados ao consumidor: *"must disclose to users that they are interacting with AI rather than a human."* … *"This disclosure must be provided at a minimum at the beginning of each chat session or in the product interface."*
- High-risk: *"High-risk Use Case Requirements apply to specific use cases that pose an elevated risk of harm to individuals."* A lista inclui emprego: *"screening, ranking, advancing, or rejecting candidates; hiring; promoting or demoting"*. O produto informa recrutadores sobre **um** candidato (dono do perfil); não decide por eles — mas está adjacente a decisões de contratação, então vale ler os requisitos (human-in-the-loop + disclosure) antes de lançar.
- "Programmatic" e "commercial" não aparecem no AUP.

### 1.4 Commercial Terms (API)
Fonte: https://www.anthropic.com/legal/commercial-terms — cabeçalho "Jun 17, 2025" (visto 2026-11-02).

- Permitido (A.1): usar os Serviços *"to power products and services Customer makes available to its own customers and end users."*
- Restrições (D.4): *"access the Services to build a competing product or service"*, *"train competing AI models or resell the Services except as expressly approved by Anthropic"*, *"reverse engineer or duplicate the Services"*, *"support any third party's attempt at any of the conduct restricted in this sentence"*.
- Dever perante usuários (D.3): *"Customer acknowledges, and must notify its Users"* que afirmações factuais nos Outputs *"should not be relied upon without independently checking their accuracy."*
- Escopo: *"Services under these Terms are not for consumer use."* Claude.ai etc. *"are governed by our Consumer Terms of Service instead."*

**Síntese (apenas do texto):** produto para terceiros ⇒ Commercial Terms + chave de API (ou Bedrock/Vertex/Foundry). Assinatura Max ⇒ Consumer Terms, uso individual, sem roteamento em nome de usuários.

---

## 2. Preços de API (páginas oficiais, 2026-11-02)

### 2.1 Anthropic — https://platform.claude.com/docs/en/about-claude/pricing

| Modelo | Input | Cache write 5m | Cache write 1h | Cache read | Output | Batch (in/out) | Janela |
|---|---|---|---|---|---|---|---|
| Claude Haiku 5.5 (prompt ≤100k) | $0.10 | $0.125 | $0.20 | $0.01 | $0.50 | $0.05 / $0.25 | 1M¹ |
| Claude Haiku 5.5 (prompt >100k) | $0.50 | $0.625 | $1.00 | $0.05 | $2.50 | $0.25 / $1.25 | 1M¹ |
| Claude Sonnet 5.5 | $2 | $2.50 | $4 | $0.10 (0.05×) | $10 | $1 / $5 | 1M |
| Claude Opus 5.5 | $4 | $5 | $8 | $0.20 (0.05×) | $20 | $2 / $10 | 1M |
| Claude Fable 5.1 | $10 | $12.50 | $20 | $0.25 (0.025×) | $50 | $5 / $25 | 1M |

Preços por MTok. Regras na mesma página: *"Cache write tokens with a 5-minute TTL are 1.25 times the base input tokens price"*, 1h = 2×; leitura 0.1× *"(0.025x on Claude Fable 5.1 … 0.05x on Claude Opus 5.5 and Claude Sonnet 5.5)"*; Batch = *"50 percent discount on both input and output tokens"*; *"Claude 4.6 and later models (except Claude Haiku 5.5) … include the full 1M token context window at standard pricing"*; ¹Haiku 5.5 é cobrado por faixa de comprimento do prompt (toda a requisição paga a faixa alta quando >100k). `inference_geo: "us"` custa 1.1× em todas as categorias; global (padrão) é preço padrão.

**Mínimo cacheável** (https://platform.claude.com/docs/en/build-with-claude/prompt-caching, visto 2026-11-02): **512 tokens** para Fable 5.1, Opus 5.5, Sonnet 5.5, Haiku 5.5 (e Opus 5, Sonnet 5, Fable 5); 1.024 para Sonnet 4.6/Opus 4.8; 4.096 para Haiku 4.5/Opus 4.6. *"Shorter prompts cannot be cached, even if marked with cache_control … no error is returned."* Até 4 breakpoints; TTL 5 min (renovado a cada hit sem custo) ou 1h.

### 2.2 OpenAI — https://developers.openai.com/api/docs/pricing (redirecionado de platform.openai.com/docs/pricing)

| Modelo | Input | Cached input | Output |
|---|---|---|---|
| gpt-5.6-sol | $4.00 | $0.40 | $20.00 |
| gpt-5.6-terra | $2.00 | $0.20 | $12.00 |
| gpt-5.6-luna | $0.20 | $0.02 | $1.20 |
| gpt-5.5 (<272K) | $5.00 | $0.50 | $30.00 |
| gpt-5.4 (<272K) | $2.50 | $0.25 | $15.00 |
| gpt-5.4-mini | $0.75 | $0.075 | $4.50 |
| gpt-5.4-nano | $0.20 | $0.02 | $1.25 |
| gpt-5-mini | $0.25 | $0.025 | $2.00 |
| gpt-5-nano | $0.05 | $0.005 | $0.40 |

Batch e Flex = 50% do Standard; "Fast" (ex-Priority) = 2×. Embeddings: text-embedding-3-small $0.02, -large $0.13. *"Regional processing (data residency) endpoints carry a 10% uplift for models released on or after March 5, 2026."*

### 2.3 Google Gemini API — https://aistudio.google.com/docs/pricing (redirecionado de ai.google.dev)

| Modelo | Input | Output | Cache read | Storage |
|---|---|---|---|---|
| Gemini 3.8 Flash / 3.6 Flash | $0.75 (até 31/12/2026; $1.50 a partir de 01/01/2027) | $3.75 ($7.50 em 2027) | $0.075 | $0.50/h |
| Gemini 3.5 Flash-Lite | $0.30 | $2.50 | $0.03 | $1.00/h |
| Gemini 3.1 Flash-Lite | $0.25 | $1.50 | $0.025 | $1.00/h |
| Gemini 2.5 Flash-Lite | $0.10 | $0.40 | $0.01 | $1.00/h |

Batch = 50%. Free tier existe para os Flash/Flash-Lite (*"Free-tier usage may be used to improve Google's products"*). Embedding: gemini-embedding-2 $0.20/MTok.

### 2.4 Claude via Bedrock / Vertex e residência no Brasil

- **Bedrock, regiões** (https://platform.claude.com/docs/en/build-with-claude/claude-in-amazon-bedrock): *"Global: … No pricing premium."* *"Regional: … Regional endpoints carry a 10 percent pricing premium over global endpoints."* Perfis geográficos existem só para **US, EU, JP, AU**. Linha da tabela: `sa-east-1 | South America (São Paulo) | Global` — ou seja, só endpoint global. A tabela da AWS (https://docs.aws.amazon.com/bedrock/latest/userguide/models-region-compatibility.html) confirma para Haiku 5.5, Sonnet 5.5 e Opus 5.5: `sa-east-1 (São Paulo) | not-supported | not-supported | not-supported | supported` (In-Region mantle / In-Region runtime / Geo / **Global**). **Não há residência de dados no Brasil para Claude na Bedrock**; a chamada pode sair de sa-east-1, mas a inferência é roteada globalmente. Preço: a página oficial da AWS (https://aws.amazon.com/bedrock/pricing/) não renderizou a tabela Anthropic no fetch; a Anthropic diz que Bedrock/Vertex têm *"independent regional pricing"*. Fonte secundária (CloudZero, atualizado 2026-10-08, https://www.cloudzero.com/blog/claude-on-aws-bedrock/): Bedrock *"matches Anthropic's own rate card dollar for dollar on global endpoints"*; Opus 5.5 $4/$20, cache read $0.20. A página da AWS traz: *"Starting October 7, 2026, cache read pricing for Claude Sonnet 5.5 is reduced by 50% from the prior rate."*
- **Vertex / Agent Platform (Google managed)** (https://platform.claude.com/docs/en/build-with-claude/claude-models-on-google-cloud/google-managed): endpoints `global`, multi-region `us`/`eu`, ou regional. *"Multi-region and regional endpoints cost 10 percent more than global endpoints."* **"Regional endpoints serve Claude Sonnet 4.6 and earlier models only. For newer models, use a global or multi-region endpoint."** Não encontrei `southamerica-east1` listado para nenhum Claude (busca em https://docs.cloud.google.com/vertex-ai/generative-ai/docs/learn/data-residency e na página de parceiros; a tabela oficial de preços https://cloud.google.com/vertex-ai/generative-ai/pricing não renderizou no fetch). Fonte secundária (https://www.clauder-navi.com/en/vertex-claude-pricing/, visto 2026-11-02): Sonnet 5 $2/$10 no global, +10% regional.
- **API direta:** `inference_geo` só oferece `us` (1.1×) ou `global`. Não há opção Brasil.

**Conclusão de residência:** nenhuma das três vias mantém a inferência de Claude no Brasil hoje. Para LGPD isso é um caso de transferência internacional (base legal/cláusulas), não um bloqueio técnico — tratar no DPA e no aviso de privacidade.

### 2.5 Tabela única (preços base por MTok, 2026-11-02)

| Provedor / modelo | In | Out | Cache read | Observação |
|---|---|---|---|---|
| Anthropic Haiku 5.5 | 0.10 | 0.50 | 0.01 | tiered >100k; 1M |
| Anthropic Sonnet 5.5 | 2.00 | 10.00 | 0.10 | 1M; mínimo cache 512 |
| Anthropic Opus 5.5 | 4.00 | 20.00 | 0.20 | 1M |
| Anthropic Fable 5.1 | 10.00 | 50.00 | 0.25 | 1M; exige retenção 30d |
| OpenAI gpt-5-nano | 0.05 | 0.40 | 0.005 | |
| OpenAI gpt-5.4-nano | 0.20 | 1.25 | 0.02 | |
| OpenAI gpt-5.4-mini | 0.75 | 4.50 | 0.075 | |
| OpenAI gpt-5.6-luna | 0.20 | 1.20 | 0.02 | |
| Google Gemini 2.5 Flash-Lite | 0.10 | 0.40 | 0.01 | deprecated |
| Google Gemini 3.1 Flash-Lite | 0.25 | 1.50 | 0.025 | |
| Google Gemini 3.8 Flash | 0.75 | 3.75 | 0.075 | promo até 31/12/2026 |
| Bedrock Claude (global) | = API | = API | = API | +10% regional (sem BR) |
| Vertex Claude (global) | = API | = API | = API | +10% us/eu; regional só ≤ Sonnet 4.6 |

---

## 3. Modelo de custo para este app

Premissas: 1 turno = **6.000 tokens de entrada** (system prompt + contexto RAG + histórico), dos quais **4.000 cacheáveis**, + **400 tokens de saída**. "Com cache" = os 4.000 lidos a preço de cache read, 2.000 a preço base, saída a preço base (estado estacionário; o custo de escrita é tratado abaixo). Preços da seção 2.

Aritmética (exemplo Sonnet 5.5):
- Sem cache: 6.000 × $2/1e6 + 400 × $10/1e6 = $0,0120 + $0,0040 = **$0,0160/turno**.
- Com cache: 4.000 × $0,10/1e6 + 2.000 × $2/1e6 + 400 × $10/1e6 = $0,0004 + $0,0040 + $0,0040 = **$0,0084/turno** (−48%).
- Escrita de cache (5 min): 4.000 × $2,50/1e6 = $0,0100 por "aquecimento" (1,25× o input base, isto é, +$0,002 sobre o custo normal daqueles 4k).

| Modelo | $/turno s/ cache | $/turno c/ cache | 1k turnos/mês | 10k | 100k |
|---|---|---|---|---|---|
| Claude Haiku 5.5 | 0,00080 | 0,00044 | $0,80 / $0,44 | $8,00 / $4,40 | $80 / $44 |
| Claude Sonnet 5.5 | 0,0160 | 0,0084 | $16 / $8,40 | $160 / $84 | $1.600 / $840 |
| Claude Opus 5.5 | 0,0320 | 0,0168 | $32 / $16,80 | $320 / $168 | $3.200 / $1.680 |
| Claude Fable 5.1 | 0,0800 | 0,0410 | $80 / $41 | $800 / $410 | $8.000 / $4.100 |
| GPT-5-nano | 0,00046 | 0,00028 | $0,46 / $0,28 | $4,60 / $2,80 | $46 / $28 |
| GPT-5-mini | 0,0023 | 0,0014 | $2,30 / $1,40 | $23 / $14 | $230 / $140 |
| GPT-5.4-nano | 0,0017 | 0,00098 | $1,70 / $0,98 | $17 / $9,80 | $170 / $98 |
| GPT-5.4-mini | 0,0063 | 0,0036 | $6,30 / $3,60 | $63 / $36 | $630 / $360 |
| GPT-5.6-luna | 0,00168 | 0,00096 | $1,68 / $0,96 | $16,80 / $9,60 | $168 / $96 |
| GPT-5.4 | 0,0210 | 0,0120 | $21 / $12 | $210 / $120 | $2.100 / $1.200 |
| Gemini 2.5 Flash-Lite | 0,00076 | 0,00040 | $0,76 / $0,40 | $7,60 / $4,00 | $76 / $40 |
| Gemini 3.1 Flash-Lite | 0,0021 | 0,0012 | $2,10 / $1,20 | $21 / $12 | $210 / $120 |
| Gemini 3.5 Flash-Lite | 0,0028 | 0,0017 | $2,80 / $1,72 | $28 / $17,20 | $280 / $172 |
| Gemini 3.8 Flash (promo) | 0,0060 | 0,0033 | $6,00 / $3,30 | $60 / $33 | $600 / $330 |
| Llama 3.3 70B @DeepInfra | 0,00073 | — | $0,73 | $7,28 | $72,80 |
| Qwen3-32B @DeepInfra | 0,00059 | — | $0,59 | $5,92 | $59,20 |
| gemma-3-27b @DeepInfra | 0,00054 | — | $0,54 | $5,44 | $54,40 |
| gpt-oss-120b @Groq | 0,00114 | — | $1,14 | $11,40 | $114 |

Leituras:
1. **No volume atual (≈1k–10k turnos/mês), o custo de API com qualquer modelo "pequeno" é de centavos a poucas dezenas de dólares** — menor que a própria assinatura Max. Sonnet 5.5 com cache fica em ~$84/mês a 10k turnos; Opus 5.5 em ~$168.
2. **Quando o cache de 5 min compensa.** Custo esperado por turno = p·read + (1−p)·write vs. base. Para Sonnet 5.5: p·0,10 + (1−p)·2,50 = 2,00 ⇒ **p ≈ 21% de hits já empata**; para Haiku 5.5, p ≈ 22%; com TTL 1h (2×) o empate sobe para ~51%. Dentro de uma conversa (turnos separados por menos de 5 min) o hit rate tende a ~100% após o 1º turno; entre conversas, a tráfego baixo, o cache estará frio. Logo: cache de 5 min por sessão, sim; TTL 1h só se houver >1 conversa a cada hora. Lembrar o mínimo de 512 tokens — o bloco cacheado (system + instruções RAG) já supera isso.
3. **Cache reduz também o rate limit consumido:** *"only uncached input tokens count toward your ITPM rate limits"* (https://platform.claude.com/docs/en/api/rate-limits).
4. **Haiku 5.5 vs Sonnet 5.5 é 19× de diferença de custo** ($0,44 vs $8,40 por 1k turnos com cache). Vale medir com o harness do Spec 052 se Haiku 5.5 passa nos casos PT-BR antes de decidir; o ponto de equilíbrio de qualidade é decisão de produto, não de custo.

---

## 4. Modelos locais só em CPU (8 vCPU, ~10 GiB utilizáveis)

### 4.1 Evidência medida de throughput (CPU, Q4)

| Fonte (visto 2026-11-02) | Hardware | Modelo | Medida |
|---|---|---|---|
| DigitalOcean, teste de 2026-08-12 (https://learnwithhasan.com/guide/self-host-ollama/) | c-8, **8 vCPU dedicadas**, 16 GB | llama3.1:8b | **6,8 tok/s** geração |
| idem | c-8 | llama3.2:3b | **12–15 tok/s** |
| idem | s-8vcpu-16gb (8 vCPU compartilhadas) | llama3.1:8b | **5,4 tok/s** |
| idem | s-4vcpu-8gb | llama3.1:8b / llama3.2:3b | 2,8 / 5–7 tok/s |
| idem, carga | c-8, 4 streams concorrentes, llama3.1:8b | — | **p95 = 128 s**; *"throughput stays flat around 7 tokens/sec total on CPU boxes"* |
| ik_llama.cpp disc. #164 (https://github.com/ikawrakow/ik_llama.cpp/discussions/164) | Ryzen 7950X desktop, AVX2, LLaMA-3.1-8B-Instruct | Q4_0 pp512 @16 threads | **153,5 t/s** (llama.cpp) / 273,5 (ik_llama) |
| idem | idem | Q4_0 tg128 @2 threads | 11,2 t/s |
| Hetzner, "community benchmarks", abril/2026 (https://clawdvps.com/providers/hetzner) | CX22 (2 vCPU, 4 GB) | Qwen2.5-Coder 7B Q4_K_M | 22 tok/s (método não descrito) |
| idem | CX32 (4 vCPU, 8 GB) | Qwen2.5 14B Q4 | 14 tok/s |
| Fedora/CPU (https://computingforgeeks.com/ollama-local-llm-fedora-cpu/, página devolveu 403 no fetch; valor via resumo de busca) | — | Llama 3.2 3B | 14–16 tok/s |
| Guia VPS 2026-08/09 (https://dev.to/hostingsift/self-hosted-llm-on-a-5-vps-in-2026-what-actually-works-5d83) | 4–8 GB VPS | 3B / 7–8B | **estimativas**: 8–15 / 4–8 tok/s |

O gargalo para **este** pipeline é o *prompt eval*, não a geração: um turno tem ~6.000 tokens de entrada. Mesmo no desktop Ryzen 7950X (16 threads, DDR5), llama.cpp processa ~153 t/s em 8B Q4 ⇒ **~40 s só para ler o prompt**; num VPS de 8 vCPU compartilhadas a largura de banda de memória é menor e o número cai (não encontrei medição pp para VPS; o DigitalOcean só mediu geração). Somando 400 tokens a ~6 tok/s (~65 s), um turno de geração local com 8B ficaria em **~1,5–3 min**. Com 3B talvez metade. O KV-cache de prefixo do llama.cpp ajuda no system prompt, mas o trecho RAG muda a cada turno.

### 4.2 Evidência de PT-BR nos modelos candidatos (cards oficiais, 2026-11-02)

| Modelo | O que o card diz | Licença |
|---|---|---|
| Llama 3.2 3B Instruct (https://huggingface.co/meta-llama/Llama-3.2-3B-Instruct) | *"English, German, French, Italian, Portuguese, Hindi, Spanish, and Thai are officially supported."* | Llama 3.2 Community License |
| Qwen3 4B/8B (https://qwenlm.github.io/blog/qwen3/) | *"Qwen3 models are supporting 119 languages and dialects"*, lista inclui Portuguese | Apache 2.0 |
| Gemma 3 4B-it (https://huggingface.co/google/gemma-3-4b-it) | *"multilingual support in over 140 languages"*; Global-MMLU-Lite 57,0; WMT24++ ChrF 48,4; XQuAD 68,0 (4B) | gemma |
| Phi-4-mini-instruct (https://huggingface.co/microsoft/Phi-4-mini-instruct) | lista de idiomas inclui Portuguese; Multilingual MMLU 49,3; MGSM 63,9; 3,8B | MIT |
| Mistral 7B Instruct v0.3 (https://huggingface.co/mistralai/Mistral-7B-Instruct-v0.3) | **nenhuma** menção a idiomas no card | Apache 2.0 |

Nenhum card traz benchmark específico de PT-BR; os números acima são multilíngues agregados. Gemma 3 4B e Qwen3 4B/8B são os que mais explicitamente se posicionam como multilíngues; Phi-4-mini e Llama 3.2 3B listam Português; Mistral 7B não.

### 4.3 Latência CPU de embeddings, reranker e Prompt Guard

| Componente | Evidência (visto 2026-11-02) |
|---|---|
| **bge-m3** (dense+sparse+multi-vector, 100+ idiomas, 8.192 tokens, MIT — https://huggingface.co/BAAI/bge-m3) | ONNX fp32 em CPU x86: **857 ms** por "embed" em documentos longos (vs 1.091 ms FlagEmbedding) — https://huggingface.co/Sophia-AI/bge-m3-onnx (CPU/threads/batch não informados). INT8 ~2× mais rápido com perda pequena (https://huggingface.co/skatzR/USER-BGE-M3-ONNX-INT8, variante fine-tuned). |
| **multilingual-e5-large** (100 idiomas, 24 camadas, dim 1024, 512 tokens, MIT — https://huggingface.co/intfloat/multilingual-e5-large) | Mr.TyDi MRR@10 70,5 (large) vs 65,9 (base). Sem latência publicada no card. |
| **nomic-embed-text-v2-moe** (475M total / 305M ativos, ~100 idiomas, 512 tokens, Apache 2.0 — https://huggingface.co/nomic-ai/nomic-embed-text-v2-moe) | MIRACL 65,80 vs **bge-m3 69,20** vs mE5-large 66,50; BEIR 52,86 vs 48,80 vs 51,40. |
| **bge-reranker-v2-m3** | CPU i5-8250U (4c/8t, AVX2, sem VNNI), ONNX int8, docs ~150 palavras, p50: **1 doc 0,95 s; 10 docs 6,1 s; 50 docs 33,8 s**; fp32 0,82 / 9,1 / 48,0 s; *"3 measured requests per cell, so indicative only"* — https://github.com/rahulnitb/bge-reranker-api |
| **Llama Prompt Guard 2 86M** (512 tokens; avaliado em *"English, French, German, Hindi, Italian, Portuguese, Spanish, and Thai"*; AUC multilíngue 0,995; Llama 4 Community License — https://huggingface.co/meta-llama/Llama-Prompt-Guard-2-86M) | Oficial: 92,4 ms/classificação em **A100** (GPU). CPU: **151 ms médio em ONNX Runtime (AMD Ryzen, sem GPU)** vs 688 ms PyTorch, 105 casos — https://github.com/crunchtools/trentina/issues/17 ; 0,5–2,1 s com 2 cores compartilhados — https://github.com/soulwhisper/mcp-guardrails/pull/130 . 22M: 19,3 ms (A100), AUC multilíngue 0,942 (mais fraco em PT). |

### 4.4 O que pode ir para local sem machucar PT-BR

| Estágio | Veredito | Por quê |
|---|---|---|
| Geração da resposta ao recrutador | **Não** em CPU | 1,5–3 min/turno com 8B Q4 (§4.1); qualidade PT-BR de 3–4B não comprovada para o caso |
| Classificação de guarda (jailbreak/injection) | **Sim** — Prompt Guard 2 86M ONNX | ~150 ms/janela em CPU desktop; esperar 0,3–0,6 s em vCPU compartilhada; avaliado em Português. Já é o objeto do Spec 055 |
| Embeddings (indexação + query) | **Sim** — bge-m3 ou multilingual-e5-base | Query curta ≪ 857 ms (medição foi em docs longos); indexação é offline. bge-m3 é o melhor no MIRACL entre os três |
| Rerank cross-encoder | **Talvez**, top-5–10 apenas | ~0,6 s/doc int8 numa CPU de laptop fraca; num EPYC 8 vCPU estimar 2–4 s para 10 docs (não medido) — aceitável só se o streaming esconder, ou usar top-5 |
| Query rewrite / HyDE | **Não síncrono**; sim em offline | Mesmo prompt curto com 3–4B ⇒ vários segundos antes do RAG |
| Juízes/avaliação, resumos de transcript, classificação de leads | **Sim**, offline/noturno | Latência irrelevante; Qwen3-8B/Gemma 3 4B no Ollama já existente; ou Batch API a 50% |

---

## 5. GPU barata se a geração tiver de ser local (ou open models hospedados)

| Opção | Preço (visto 2026-11-02) | Serve para |
|---|---|---|
| Hetzner GEX45 (RTX PRO 4000 Blackwell 24 GB, 64 GB RAM) | **€214/mês + €209 setup** — https://www.hetzner.com/dedicated-rootserver/matrix-gpu/ | 8B–14B Q4/FP8 com folga; servidor dedicado, sem cobrança por hora |
| Hetzner GEX63 (RTX PRO 6000 96 GB) | €999/mês + €999 setup | 70B Q4 |
| Contabo (via GetDeploying, dados de 2026-09-18) | L40S 48 GB **$1,07/GPU-h reservado 1 mês** (~$770/mês); RTX PRO 5000 48 GB $1,07/h — https://getdeploying.com/contabo (site oficial devolveu 403) | 32B Q4 |
| OVHcloud Public Cloud | L4 24 GB **"From $1 /hour"**; L40S **"From $1.80 /hour"**; V100S $0,88/h — https://us.ovhcloud.com/public-cloud/gpu/ ; price list cita l4-1-gpu $0,91/h ≈ $662/mês (https://www.ovhcloud.com/en/public-cloud/prices/, via busca) | L4: 8B FP8/Q4 |
| RunPod Pods (Secure / Community) | L4 $0,59 / $0,44; A5000 $0,27 / $0,16; A40 $0,59 / $0,35; RTX 4090 $0,89 / $0,34; L40S $1,09 / $0,79; A100 80 GB $1,79 / $1,19; H100 PCIe $2,89 / $1,99 — https://www.runpod.io/pricing | Pod sempre ligado: 4090 Community ≈ $245/mês |
| RunPod Serverless | 16 GB (A4000…) $0,58/h; 24 GB (L4/A5000/3090) $0,75/h; 48 GB (L40S) $1,75/h; 80 GB A100 $2,72/h; H100 $5,39/h — mesma página | Pagamento por segundo de execução; cold start |
| Modal | L4 $0,000222/s (≈$0,80/h); A10 $0,000306/s (≈$1,10/h); L40S ≈$1,95/h; A100 80 GB ≈$2,50/h; H100 ≈$3,95/h; CPU $0,0000131/core/s; **$30/mês de crédito grátis** — https://modal.com/pricing | Serverless; a tráfego baixo o crédito cobre |
| Vast.ai (marketplace) | RTX 4090 mediana ~$0,39–0,52/h; RTX A4000 ~$0,10/h; L4 ~$0,33/h — agregadores https://computeprices.com/providers/vast/gpus/rtxa4000 , https://deploybase.ai/articles/vast-ai-gpu-cloud-pricing-complete-guide-vs-hr-for-every-gpu (a tabela oficial em https://vast.ai/pricing é JS e não renderizou) | Mais barato, menos SLA |
| **Hospedados (por MTok)** | | |
| DeepInfra — https://deepinfra.com/pricing | Llama-3.3-70B-Instruct-Turbo **$0,10 / $0,32**; Llama-3.1-8B $0,02/$0,04; Qwen3-32B $0,08/$0,28; Qwen3-14B $0,12/$0,24; gemma-3-27b-it $0,08/$0,16; gemma-3-4b-it $0,05/$0,10; **bge-m3 embeddings $0,01/MTok**; GPUs A100 $1,49/h, H100 $2,90/h | Melhor relação para open models sem operar GPU |
| Groq — https://console.groq.com/docs/models | gpt-oss-120b $0,15/$0,60 (500 T/s); gpt-oss-20b $0,075/$0,30 (1000 T/s); Llama 3.3 70B e 3.1 8B aparecem como "ContactSales" na página oficial; secundário (CloudZero, atualizado 2026-10-21, preços de abril/2026): Llama 3.3 70B $0,59/$0,79, Llama 3.1 8B $0,05/$0,08, qwen3-32b $0,29/$0,59 — https://www.cloudzero.com/blog/groq-pricing/ ; Prompt Guard 2 86M $0,04/$0,04 (preview) | Latência mínima |
| Together — https://www.together.ai/pricing | gpt-oss-120B $0,15/$0,60; Qwen3-235B-A22B $0,20/$0,60; Llama 3 8B Lite $0,14/$0,14; H100 dedicado $5,49/h (cluster $3,99) | |
| Fireworks — https://fireworks.ai/pricing | H100 $8,00/h; H200 $8,00/h; B200 $13,00/h on-demand; *"Region-restricted deployments are priced at a 1.5x premium"*; tabela serverless não renderizou | |

**Leitura:** a 10k turnos/mês, Llama 3.3 70B na DeepInfra custa ~$7/mês (§3) — menos que 1 hora de qualquer GPU dedicada por mês. Uma GPU própria (GEX45 €214/mês ≈ 100k+ turnos de Sonnet 5.5 com cache) só se justifica por residência/privacidade ou volume ≫ 100k turnos/mês. Nenhum provedor acima oferece GPU no Brasil nas páginas consultadas.

---

## 6. Técnicas de custo/eficiência com números medidos

1. **Prompt caching (Anthropic).** Write 1,25× (5 min) ou 2× (1h); read 0,05× em Sonnet/Opus 5.5, 0,025× em Fable 5.1, 0,1× nos demais; mínimo 512 tokens; hits não contam no ITPM (https://platform.claude.com/docs/en/build-with-claude/prompt-caching e …/api/rate-limits). **O que quebra o cache** (tabela da mesma página): mudar tool definitions invalida tudo; ligar/desligar web search ou citations invalida system+messages; `speed` idem; `tool_choice`, imagens, parâmetros de thinking/effort invalidam messages; *"Cache hits require 100 percent identical prompt segments"*. Na prática: timestamp, nome do visitante ou id de sessão dentro do system prompt zeram o cache — colocar depois do breakpoint. Ordem: `tools` → `system` → `messages`.
2. **Cache semântico de respostas.** Redis LangCache: headline *"Save 90% on API costs"*; depoimento de cliente *"70% cache hit rate"* e *"4X faster"* (https://redis.io/langcache/). GPTCache: headline *"Slash Your LLM API Costs by 10x, Boost Speed by 100x"*, sem hit rate publicado (https://github.com/zilliztech/GPTCache). Pesquisa: 61,6–68,8% em datasets controlados; relatos de produção 20–45%, e 5–15% para consultas conversacionais voláteis (arXiv 2510.26835, via https://dev.to/gauravdagde/llm-semantic-caching-the-95-hit-rate-myth-and-what-production-data-actually-shows-8ga e https://venturebeat.com/orchestration/why-your-llm-bill-is-exploding-and-how-semantic-caching-can-cut-it-by-73 , caso de 67% hits/−73% custo). Para um chatbot sobre um único candidato, perguntas recorrentes ("qual o stack dele?", "está aberto a remoto?") são candidatas; cuidado com falso-positivo por visitante/tenant.
3. **Roteamento de modelos (RouteLLM).** *"cost reductions of over 85% on MT Bench, 45% on MMLU, and 35% on GSM8K"* mantendo 95% do desempenho do GPT-4; no MT Bench apenas **14% das chamadas** foram ao modelo forte (router MF com dados aumentados); *"over 40% cheaper"* que routers comerciais (https://lmsys.org/blog/2024-07-01-routellm/ ; repo https://github.com/lm-sys/RouteLLM). Aqui o análogo é Haiku 5.5 por padrão e Sonnet 5.5 só em perguntas comparativas/abertas — mas caches são por modelo, então o roteamento sacrifica reuso de cache.
4. **Compressão de prompt (LLMLingua-2).** *"compression ratios of 2x-5x"*, *"3x-6x faster than existing prompt compression methods"*, *"end-to-end latency by 1.6x-2.9x"* (https://arxiv.org/abs/2403.12968); modelos `llmlingua-2-xlm-roberta-large` / `bert-base-multilingual` (https://github.com/microsoft/LLMLingua). Útil para encolher chunks RAG; multilingue por construção (XLM-R), mas o efeito em PT-BR deve ser medido no harness.
5. **Limitar tokens de saída.** OpenAI: *"Requesting a large amount of generated tokens completions can lead to increased latencies"*; respostas com `max_tokens` menor *"incur less latency"* (https://developers.openai.com/api/docs/guides/production-best-practices). Anthropic: OTPM conta só tokens realmente gerados, *"there is no rate limit downside to setting a higher max_tokens value"* (rate-limits) — ou seja, cap por instrução no prompt + `max_tokens` como teto de segurança.
6. **Streaming para latência percebida.** OpenAI: `stream: true` *"makes the model start returning tokens as soon as they are available"*, não reduz o tempo total (mesma página). Anthropic recomenda streaming para requisições longas e o SDK valida que não-streaming não exceda 10 min (https://platform.claude.com/docs/en/api/errors).
7. **Batch API para juízes/avaliações offline.** 50% em Anthropic, OpenAI e Gemini (§2). Spec 052 (harness) e classificação retroativa de transcripts são candidatos óbvios; resultados chegam fora de ordem, chavear por `custom_id`.
8. **Reuso de embeddings.** Cache de embedding por hash do texto normalizado evita re-embutir chunks e queries repetidas; a entrada é determinística, logo o hit é exato (sem risco semântico). Custo de referência externo: bge-m3 $0,01/MTok na DeepInfra; local é ~grátis em CPU (§4.3).
9. **Cascata SLM-first.** Prompt Guard 2 (86M) → regra/regex → Haiku 5.5 → Sonnet 5.5 apenas no que escapar. O RouteLLM (item 3) é a versão aprendida disso.

---

## 7. Prontidão para produção — referências

**Tiers e limites (Anthropic, https://platform.claude.com/docs/en/api/rate-limits, 2026-11-02).** Caps mensais: **Start $500, Build $1.000, Scale $200.000**; *"New organizations … may start in the Evaluation tier, with limits below the standard limits"*. Start tier, Haiku 5.5 / Sonnet 5.5 / Opus 5.5: **4.000 RPM, 2.000.000 ITPM, 400.000 OTPM**; Fable 5.x 4.000 RPM / 500k ITPM / 100k OTPM. Ao bater o cap: HTTP 429 com `error_code: enforced_spend_limit_reached` e **sem `retry-after`** (*"Retrying, including the SDK's automatic retries, fails until access resumes"*). Headers: `retry-after`, `anthropic-ratelimit-{requests,tokens,input-tokens,output-tokens}-{limit,remaining,reset}`. Token bucket; *"a rate of 60 requests per minute (RPM) might be enforced as 1 request per second"*. Limites por workspace podem ser definidos abaixo do limite da organização — mecanismo para isolar tenants/ambientes (DEV vs PROD).

**Erros e retries (https://platform.claude.com/docs/en/api/errors).** 429 `rate_limit_error`, 500 `api_error` (*"Retry the request with exponential backoff"*), 504 `timeout_error`, **529 `overloaded_error`** (*"high traffic across all users"*). *"The official SDK automatically retries transient failures … with exponential backoff, twice by default, honoring the retry-after header"*; `max_retries` configurável. Toda resposta traz `request-id` — logar sempre. Streaming ou Batch para requisições >10 min; erros podem ocorrer após HTTP 200 em SSE.

**OpenAI (https://developers.openai.com/api/docs/guides/rate-limits).** Tiers: Free $100/mês; Build ($5 em créditos) $500; Launch ($100) $5.000; Grow ($500) $200.000. Backoff: *"Treat this value as a minimum: wait at least that long and add a small random delay"*; sem header ⇒ exponencial com jitter; *"Cap both the number of attempts and the total retry time"*; *"Don't retry quota, billing, or other errors that require user action"*; requisições falhas contam no limite. Headers `x-ratelimit-{limit,remaining,reset}-{requests,tokens}`.

**Timeouts.** SDK Anthropic: default 10 min; TS em ms, Python em s (skill `claude-api`, seção Client config). Para um chat, timeout de aplicação de 30–60 s com streaming e cancelamento no cliente é o padrão prático (recomendação, não citação).

**Idempotência.** Nem a página de produção da OpenAI nem a de erros da Anthropic documentam idempotency keys para `/v1/messages`. Tratar na aplicação: id de mensagem gerado no cliente, persistido antes da chamada, e retry só do lado do servidor com o mesmo id — evita cobrar duas vezes por reenvio do usuário.

**Cotas por usuário/tenant.** Não há número oficial; o mecanismo oficial é limite por workspace (Anthropic) e por projeto (OpenAI, headers `x-ratelimit-*-project-tokens`). Para o app: cota diária de turnos por visitante anônimo (por sessão + IP) e por tenant, com 429 próprio e mensagem em PT/EN; alertas de gasto (OpenAI: *"Set spend alerts on the limits page"*; Anthropic: spend limit próprio abaixo do cap retorna 400 `invalid_request_error`).

**Status pages.** https://status.claude.com/ lista *Claude API (api.anthropic.com)*, *claude.ai*, *Claude Code*, *Claude Console*, com assinatura por e-mail, SMS, Slack, Microsoft Teams, **webhook**, Atom e RSS. https://status.openai.com/ ("OpenAI Status") lista *APIs (14 components)*, *ChatGPT*, *Codex* etc. Ligar o webhook ao alerta operacional do host.

**Observabilidade — OpenTelemetry GenAI.** As convenções saíram do repositório principal: *"GenAI semantic conventions have moved to the OpenTelemetry GenAI semantic conventions repository"* (https://opentelemetry.io/docs/specs/semconv/gen-ai/) → https://github.com/open-telemetry/semantic-conventions-genai . Status nos documentos de spans e métricas: **"Status: [Development]"** (visto 2026-11-02); métricas `gen_ai.client.operation.duration`, `gen_ai.server.request.duration`, `gen_ai.server.time_per_output_token`, `gen_ai.server.time_to_first_token` (unidade `s`), token usage em `gen_ai.client.inference.usage.*`; atributos `gen_ai.operation.name`, `gen_ai.provider.name`, `gen_ai.request.model`. Ou seja: ainda instável; nomear atributos próprios num namespace (`im.*`) e mapear quando estabilizar. O ledger `llm_usage_event` já existente é o lugar para `request-id`, cache_read/creation tokens e modelo *efetivo*.

**Langfuse self-hosted.** *"This repository is MIT licensed, except for the ee folders."* (https://github.com/langfuse/langfuse); infraestrutura: Langfuse Web + Worker, **PostgreSQL, Redis/Valkey, ClickHouse, S3/blob** (https://langfuse.com/self-hosting); Docker Compose descrito como *"Single VM without high availability, scaling, or backups"*. Pesado para um VPS com 11 GiB livres que já roda Postgres+pgvector e Ollama.

**Arize Phoenix self-hosted.** *"licensed under the terms of the Elastic License 2.0 (ELv2)"*; *"built on top of OpenTelemetry"*; `pip install arize-phoenix` + `phoenix serve`, imagens no Docker Hub, *"Pin to a specific version … for production"* (https://github.com/Arize-ai/phoenix , https://arize.com/docs/phoenix/self-hosting). Um container, OTLP nativo — encaixa melhor no host atual (e na regra de imagem com tag fixa).

---

## 8. Síntese operacional

1. **Termos:** o modo atual (CLI sob Max atrás de um proxy servindo visitantes) é exatamente o que a página legal do Claude Code diz não ser permitido; a saída documentada é chave de API sob Commercial Terms (ou Bedrock/Vertex). Não há residência Brasil para Claude em nenhuma via; regional +10% só US/EU/JP/AU.
2. **Custo:** no volume atual, API Haiku 5.5 com cache ≈ $0,44/1k turnos; Sonnet 5.5 ≈ $8,40/1k; Opus 5.5 ≈ $16,80/1k. Em 100k turnos/mês, Sonnet 5.5 com cache ≈ $840. Cache de 5 min compensa a partir de ~21% de hits — garantido dentro de uma sessão.
3. **Local em CPU:** geração não (minutos por turno com prompt de 6k); guarda (Prompt Guard 2 86M ONNX), embeddings (bge-m3 / mE5) e trabalho offline (juízes, resumos) sim.
4. **GPU:** só faz sentido por privacidade/volume; a opção mais barata "sempre ligada" na Europa é Hetzner GEX45 (€214/mês); para open models por token, DeepInfra (Llama 3.3 70B $0,10/$0,32).
5. **Produção:** retries com backoff honrando `retry-after`, cap de tentativas, idempotência própria, cotas por visitante/tenant, webhook do status page, `request-id` + tokens de cache no ledger, Phoenix (ELv2) para traces.

---

## Fontes (todas vistas em 2026-11-02)

**Termos**
- https://www.anthropic.com/legal/consumer-terms
- https://www.anthropic.com/legal/aup
- https://www.anthropic.com/legal/commercial-terms
- https://code.claude.com/docs/en/legal-and-compliance
- https://alternativeto.net/news/2026/2/anthropic-officially-bans-using-subscription-authentication-for-third-party-claude-use (secundária)
- https://winbuzzer.com/2026/02/19/anthropic-bans-claude-subscription-oauth-in-third-party-apps-xcxwbn/ (secundária)

**Preços e plataformas**
- https://platform.claude.com/docs/en/about-claude/pricing
- https://platform.claude.com/docs/en/build-with-claude/prompt-caching
- https://platform.claude.com/docs/en/api/rate-limits
- https://platform.claude.com/docs/en/api/errors
- https://platform.claude.com/docs/en/build-with-claude/claude-in-amazon-bedrock
- https://docs.aws.amazon.com/bedrock/latest/userguide/models-region-compatibility.html
- https://aws.amazon.com/bedrock/pricing/ (tabela Anthropic não renderizou)
- https://www.cloudzero.com/blog/claude-on-aws-bedrock/ (secundária, atualizada 2026-10-08)
- https://platform.claude.com/docs/en/build-with-claude/claude-models-on-google-cloud/google-managed
- https://cloud.google.com/vertex-ai/generative-ai/pricing (não renderizou)
- https://www.clauder-navi.com/en/vertex-claude-pricing/ (secundária)
- https://developers.openai.com/api/docs/pricing
- https://aistudio.google.com/docs/pricing

**CPU / modelos locais**
- https://learnwithhasan.com/guide/self-host-ollama/ (DigitalOcean, 2026-08-12)
- https://github.com/ikawrakow/ik_llama.cpp/discussions/164
- https://clawdvps.com/providers/hetzner
- https://dev.to/hostingsift/self-hosted-llm-on-a-5-vps-in-2026-what-actually-works-5d83
- https://computingforgeeks.com/ollama-local-llm-fedora-cpu/ (403 no fetch; via busca)
- https://huggingface.co/meta-llama/Llama-3.2-3B-Instruct
- https://qwenlm.github.io/blog/qwen3/
- https://huggingface.co/google/gemma-3-4b-it
- https://huggingface.co/microsoft/Phi-4-mini-instruct
- https://huggingface.co/mistralai/Mistral-7B-Instruct-v0.3
- https://huggingface.co/BAAI/bge-m3
- https://huggingface.co/Sophia-AI/bge-m3-onnx
- https://huggingface.co/skatzR/USER-BGE-M3-ONNX-INT8
- https://huggingface.co/intfloat/multilingual-e5-large
- https://huggingface.co/nomic-ai/nomic-embed-text-v2-moe
- https://github.com/rahulnitb/bge-reranker-api
- https://huggingface.co/meta-llama/Llama-Prompt-Guard-2-86M
- https://github.com/crunchtools/trentina/issues/17
- https://github.com/soulwhisper/mcp-guardrails/pull/130

**GPU e open models hospedados**
- https://www.hetzner.com/dedicated-rootserver/matrix-gpu/
- https://getdeploying.com/contabo (Contabo oficial devolveu 403)
- https://us.ovhcloud.com/public-cloud/gpu/ ; https://www.ovhcloud.com/en/public-cloud/prices/
- https://www.runpod.io/pricing
- https://modal.com/pricing
- https://computeprices.com/providers/vast/gpus/rtxa4000 ; https://deploybase.ai/articles/vast-ai-gpu-cloud-pricing-complete-guide-vs-hr-for-every-gpu (Vast.ai oficial é JS)
- https://deepinfra.com/pricing
- https://console.groq.com/docs/models ; https://www.cloudzero.com/blog/groq-pricing/ (secundária)
- https://www.together.ai/pricing
- https://fireworks.ai/pricing

**Técnicas**
- https://redis.io/langcache/
- https://github.com/zilliztech/GPTCache
- https://dev.to/gauravdagde/llm-semantic-caching-the-95-hit-rate-myth-and-what-production-data-actually-shows-8ga ; https://venturebeat.com/orchestration/why-your-llm-bill-is-exploding-and-how-semantic-caching-can-cut-it-by-73 ; https://arxiv.org/pdf/2510.26835
- https://lmsys.org/blog/2024-07-01-routellm/ ; https://github.com/lm-sys/RouteLLM ; https://arxiv.org/abs/2406.18665
- https://arxiv.org/abs/2403.12968 ; https://github.com/microsoft/LLMLingua
- https://developers.openai.com/api/docs/guides/production-best-practices

**Produção / observabilidade**
- https://developers.openai.com/api/docs/guides/rate-limits
- https://status.claude.com/ ; https://status.openai.com/
- https://opentelemetry.io/docs/specs/semconv/gen-ai/ ; https://github.com/open-telemetry/semantic-conventions-genai (docs/gen-ai/gen-ai-spans.md, gen-ai-metrics.md)
- https://langfuse.com/self-hosting ; https://github.com/langfuse/langfuse
- https://arize.com/docs/phoenix/self-hosting ; https://github.com/Arize-ai/phoenix
