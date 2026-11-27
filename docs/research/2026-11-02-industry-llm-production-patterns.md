# Parte 1 — Paper LinkedIn (RAG + KG) e casos da indústria de LLM em produção

> Pesquisa feita em 2026-11-02. Toda afirmação traz a URL da fonte inline. Onde a página primária recusou o acesso (HTTP 403) e usei um resumo de terceiros, isso está indicado explicitamente.

---

## 1. Resumo do paper

**"Retrieval-Augmented Generation with Knowledge Graphs for Customer Service Question Answering"** — Zhentao Xu, Mark Jerome Cruz, Matthew Guevara, Tie Wang, Manasi Deshpande, Xiaofeng Wang, Zheng Li (LinkedIn). SIGIR '24, Washington DC, 14–18 jul 2024. Short paper de 5 páginas, arXiv:2404.17723v2 (6 mai 2024), DOI 10.1145/3626772.3661370. Fonte: [PDF no arXiv](https://arxiv.org/pdf/2404.17723) e [versão HTML](https://arxiv.org/html/2404.17723).

### 1.1 Problema (Seção 1, *Introduction*)

O suporte técnico de customer service resolve a maioria das dúvidas reaproveitando tickets passados. O RAG "convencional" trata os tickets (Jira) como texto plano: fatia em *chunks* para caber na janela do modelo de embedding, indexa cada chunk e, na hora de responder, recupera os top-k chunks como contexto do LLM. Os autores apontam duas limitações nomeadas ([Seção 1](https://arxiv.org/pdf/2404.17723)):

- **Limitation 1 — *Compromised Retrieval Accuracy from Ignoring Structures*:** tickets têm estrutura interna (campos) e são interligados ("issue A is related to / copied from / caused by issue B"). Comprimir em chunks perde essa informação.
- **Limitation 2 — *Reduced Answer Quality from Segmentation*:** cortar um ticket longo em pedaços fixos separa partes logicamente ligadas — o exemplo dado é a descrição do problema no início e a solução no fim do mesmo ticket, que acabam em chunks diferentes e geram respostas incompletas.

### 1.2 Arquitetura (Seção 3, *Methods*)

O sistema tem **duas fases**: construção do grafo de conhecimento (offline) e recuperação + resposta (online). A Figura 1 mostra o fluxo em 6 passos: (1) *intra-ticket tree parsing*, (2) *inter-ticket connection (implicit EBR, explicit)*, (3) *text-embedding generation for node values* → Vector DB e Graph DB; (4) *Entity Detection + Intent Classification*, (5) *Embedding-based Retrieval + Filtering*, (6) *Answer Generation* ([Fig. 1](https://arxiv.org/html/2404.17723)).

**3.1.1 Graph Structure Definition — arquitetura em dois níveis**

- **Intra-issue Tree T_i(N, E, R):** cada ticket t_i vira uma árvore; cada nó n é identificado pelo par (i, s), onde s é uma seção do ticket (Summary, Description, Priority…). Arestas e tipos de relação R capturam a hierarquia entre seções. Na Figura 1 as relações aparecem como `HAS_SUMMARY`, `HAS_DESCRIPTION`, `HAS_ISSUE_DESCRIPTION`, `HAS_STEPS_TO_REPRODUCE`, `HAS_ROOT_CAUSE`, `HAS_PRIORITY`, `HAS_IMPACT_AREA`, `HAS_FIELDS`, `HAS_COMMENTS`.
- **Inter-issue Graph G(T, E, R):** liga árvores entre si com dois tipos de aresta:
  - **Explícitas E_exp** — vindas dos próprios campos do Jira (no exemplo, `CLONE_FROM`/`CLONE_TO` entre ENT-22970 e PORT-133061).
  - **Implícitas E_imp** — `SIMILAR_TO`, derivadas de similaridade de cosseno entre embeddings dos **títulos** dos tickets acima de um limiar θ: `E_imp = {(T_i, T_j) | cos(embed(T_i), embed(T_j)) ≥ θ}`. O valor de θ não é informado; os autores dizem que o método é "adaptable to specific use cases".

**3.1.2 Knowledge Graph Construction — parsing híbrido**

`t_i = t_i,rule ∪ t_i,llm` e `T_i = RuleParse(t_i,rule) + LLMParse(t_i,llm, T_template, prompt)`.

- **Regras** para campos pré-definidos — o exemplo é "code sections identified via keywords".
- **LLM** para o texto que não cede a regras, **guiado por um template YAML `T_template`** que representa "the ticket sections routinely utilized by customer support". O template em si não é reproduzido no paper; os nomes de seção citados no texto são *issue summary*, *issue description*, *steps to reproduce*, *fix solution*, *priority*, *root cause*.
- As conexões implícitas usam "embedding techniques and a threshold mechanism to discern the most relevant tickets for each issue ticket".

**3.1.3 Embedding Generation**

Embeddings só para nós de seções ricas em texto (*issue summary*, *issue description*, *steps to reproduce*), com modelos pré-treinados (BERT e E5), armazenados em banco vetorial (Qdrant). Decisão com justificativa explícita: na maioria dos casos o texto de um nó cabe na janela do embedding; quando não cabe, "we can safely divide the text into smaller chunks for individual embedding without worrying about quality **since the text all belong to the same section**" — ou seja, o chunking continua existindo, mas confinado dentro de uma seção, o que neutraliza a Limitation 2 ([Seção 3.1.3](https://arxiv.org/pdf/2404.17723)).

**3.2.1 Query Entity Identification and Intent Detection**

Um LLM, com "a suitable prompt" e o mesmo template, extrai de cada pergunta q: `P, I = LLM(q, T_template, prompt)`, onde P é um `Map(N → V)` de seção → valor mencionado e I é o conjunto de intenções (seções do template que o usuário quer obter). Exemplo do paper: q = "How to reproduce the login issue where a user can't log in to LinkedIn?" → `P = Map("issue summary" → "login issue", "issue description" → "user can't log in to LinkedIn")`, `I = Set("fix solution")`. Os autores destacam a "notable flexibility in accommodating varied query formulations" como a razão de usar LLM aqui em vez de regras.

**3.2.2 Embedding-based Retrieval of Sub-graphs — duas etapas**

1. **EBR-based ticket identification:** para cada par (k, v) ∈ P, calcula-se cosseno entre embed(v) e todos os nós da seção k; agrega-se por ticket somando as contribuições dos nós do mesmo ticket e seleciona-se os top K_ticket:
   `S_Ti = Σ_(k,v)∈P Σ_n∈Ti 𝟙{n.sec = k} · cos(embed(v), embed(n.text))`.
   Justificativa: "This method presupposes that the occurrence of multiple query entities is indicative of pertinent links, thus improving retrieval precision" — a busca é **por seção**, não sobre o ticket inteiro, e um ticket que casa em várias seções sobe no ranking. K_ticket não é informado.
2. **LLM-driven subgraph extraction:** o LLM **reescreve a pergunta** substituindo a descrição pelo ID recuperado ("how to reproduce the issue where user saw 'csv upload error in updating user email' with major priority due to a data issue" → "how to reproduce 'ENT-22970'") e a **traduz para Cypher** (Neo4j):
   `MATCH (j:Ticket {ticket_ID: 'ENT-22970'}) -[:HAS_DESCRIPTION]-> (description:Description) -[:HAS_STEPS_TO_REPRODUCE]-> (steps_to_reproduce:StepsToReproduce) RETURN steps_to_reproduce.value`.
   Os autores notam que essa formulação "is sufficiently versatile to retrieve information across subgraphs, whether they originate from the same tree or distinct trees".

**3.2.3 Answer Generation**

O LLM atua "as a decoder" sobre o que o Cypher devolveu mais a pergunta original. **Fallback de produção:** "if query execution encounters issues, a fallback mechanism reverts to a baseline text-based retrieval method" — o RAG convencional continua instalado como rede de segurança.

### 1.3 Prompts

O paper **não reproduz nenhum prompt** verbatim. Há três chamadas de LLM descritas apenas em alto nível: (a) `LLMParse` para parsear o ticket conforme o YAML template; (b) extração de entidades/intenção `LLM(q, T_template, prompt)`; (c) reescrita da query + tradução para Cypher + geração da resposta final. O que se pode inferir com segurança é que o mesmo template YAML é o contrato compartilhado entre o parser de tickets e o parser de perguntas — isso é o que faz as chaves de P casarem com as seções do grafo ([Seções 3.1.2 e 3.2.1](https://arxiv.org/pdf/2404.17723)).

### 1.4 Avaliação (Seção 4, *Experiment*)

- **Dataset:** um "golden" dataset curado "comprising typical queries, support tickets, and their authoritative solutions". Tamanho não informado.
- **Controle:** "conventional text-based EBR". **Mesmo LLM (GPT-4) e mesmo modelo de embedding (E5)** nos dois braços — a comparação isola a estratégia de indexação/recuperação.
- **Métricas:** MRR, Recall@K, NDCG@K para recuperação; BLEU, ROUGE, METEOR para geração.

**Table 1: Retrieval Performance** ([Seção 4.2](https://arxiv.org/pdf/2404.17723))

| | MRR | Recall@1 | Recall@3 | NDCG@1 | NDCG@3 |
|---|---|---|---|---|---|
| Baseline | 0.522 | 0.400 | 0.640 | 0.400 | 0.520 |
| Experiment | 0.927 | 0.860 | 1.000 | 0.860 | 0.946 |

0.927/0.522 − 1 = **+77,6% em MRR** (o número do abstract).

**Table 2: Question Answering Performance**

| | BLEU | METEOR | ROUGE |
|---|---|---|---|
| Baseline | 0.057 | 0.279 | 0.183 |
| Experiment | 0.377 | 0.613 | 0.546 |

BLEU sobe **+0,32** em termos absolutos (0.377 − 0.057).

### 1.5 Produção (Seção 5, *Production Use Case*)

Implantado no time de customer service do LinkedIn "covering multiple product lines" por ~6 meses. O time foi **dividido aleatoriamente** em dois grupos (usa a ferramenta vs. método manual).

**Table 3: Customer Support Issue Resolution Time**

| Grupo | Mean | P50 | P90 |
|---|---|---|---|
| Tool Not Used | 40 h | 7 h | 87 h |
| Tool Used | 15 h | 5 h | 47 h |

Mediana **−28,6%** (7 h → 5 h); média −62,5%; P90 −46%. A cauda cai mais que a mediana, o que sugere que o ganho vem sobretudo dos casos difíceis em que o agente não lembrava do ticket antigo.

### 1.6 Decisões de design e justificativas

| Decisão | Justificativa dada |
|---|---|
| Árvore por ticket + grafo entre tickets | Preservar estrutura (Limitation 1) e evitar cortar problema/solução (Limitation 2) |
| Parsing híbrido regras + LLM com template YAML | Regras onde o campo é determinístico; LLM só para texto livre, guiado por um esquema fixo |
| Embedding por nó/seção, não por ticket | Chunking seguro dentro da seção; busca por campo |
| Score = soma de cossenos por seção | Múltiplas entidades casando é sinal de relevância |
| Reescrita + Cypher em vez de dump do ticket | Recupera exatamente o sub-grafo pedido, mesmo atravessando `CLONE`/`SIMILAR_TO` |
| Fallback para RAG textual | "robust online serving" |
| Mesmo GPT-4/E5 nos dois braços | Isolar o efeito da representação |

### 1.7 Limitações e trabalho futuro (Seção 6)

Futuro declarado: (1) "developing an automated mechanism for extracting graph templates" — hoje o YAML é feito à mão; (2) "dynamic updates to the knowledge graph based on user queries"; (3) aplicar fora de customer service. Limitações não declaradas mas visíveis: tamanho do golden set ausente; θ e K_ticket ausentes; sem ablation (quanto vem da árvore vs. dos links inter-ticket vs. do Cypher); métricas de geração baseadas em n-gramas (BLEU/ROUGE) contra uma única solução "autoritativa"; a avaliação de produção mede tempo, não qualidade da resposta; nenhuma análise de custo/latência das 3+ chamadas de LLM por pergunta.

---

## 2. Lições reutilizáveis do paper

1. **Dados semiestruturados merecem parsing semiestruturado.** Tickets, currículos, vagas, logs de chat têm campos. Um template de seções (YAML) + regras para campos fixos + LLM só para texto livre dá um grafo barato de construir e auditável ([3.1.2](https://arxiv.org/pdf/2404.17723)).
2. **Chunk dentro da seção, nunca através dela.** O ganho de BLEU (0.057 → 0.377) vem em boa parte de não separar problema e solução. Em qualquer RAG, o limite do chunk deve respeitar o limite semântico do documento ([3.1.3](https://arxiv.org/pdf/2404.17723)).
3. **Recupere por campo, agregue por documento.** Extrair `{seção → valor}` da pergunta e somar cossenos por seção é uma forma simples de "filtro estruturado + busca vetorial" sem precisar de um banco vetorial híbrido ([3.2.2](https://arxiv.org/pdf/2404.17723)).
4. **Intenção = qual seção devolver.** Tratar a intenção como o nome da seção-alvo (`fix solution`, `steps to reproduce`) fecha o loop entre esquema e resposta e evita devolver o ticket inteiro ao LLM ([3.2.1](https://arxiv.org/pdf/2404.17723)).
5. **Grafo não substitui o vetor — complementa.** A busca vetorial escolhe o ticket; o grafo (Cypher) navega até a informação. Os links explícitos vêm de graça do Jira; os implícitos custam um embedding de título e um limiar.
6. **Fallback obrigatório.** A geração de Cypher por LLM falha; quando falha, o sistema volta ao RAG textual. Nunca lançar a via "esperta" sem a via "burra" atrás ([3.2.3](https://arxiv.org/pdf/2404.17723)).
7. **Avaliação em dois níveis:** métricas offline (MRR/BLEU) com LLM e embedding **fixos** nos dois braços, depois um experimento randomizado em produção com uma métrica operacional (tempo de resolução P50/P90). Reportar P90, não só a mediana ([Seções 4 e 5](https://arxiv.org/pdf/2404.17723)).
8. **O que ficou fora de escopo e por quê:** nada de fine-tuning, nada de modelos próprios — GPT-4 e E5 pré-treinados; o esforço inteiro foi em representação e recuperação. É uma pista forte de onde está a alavanca em sistemas de suporte: nos dados, não no modelo.

---

## 3. Casos da indústria (fontes primárias, 2023–2026)

### 3.1 LinkedIn — "Musings on Building a Generative AI Product" (abr 2024)

**O que:** assistente Premium que transforma posts e vagas em ponto de partida (resumo, fit para a vaga, conselhos). **Arquitetura:** RAG em 3 passos — *Routing* (classifica se está em escopo e qual dos "dozens of agents" atende), *Retrieval* (recall; chama APIs internas ou Bing) e *Generation* (precisão). APIs internas viram "skills" com descrição em linguagem natural + schema simplificado ([fonte](https://www.linkedin.com/blog/engineering/generative-ai/musings-on-building-a-generative-ai-product)).
**Hacks:** modelos pequenos para routing/retrieval, grandes para geração; EBR em memória como "poor man's fine-tuning" para injetar exemplos no prompt; YAML em vez de JSON por gastar menos tokens; **parser YAML defensivo** que corrige erros comuns antes de parsear — a taxa de saída inválida caiu de ~10% para ~0,01%; streaming fim a fim com disparo de chamadas de API assim que os parâmetros aparecem no stream; pipeline assíncrona.
**O que deu errado:** 80% da experiência no 1º mês, depois ~4 meses tentando passar de 95% ("false sense of 'almost there'"); avaliação automática ainda era "the holy grail" — a quality foi medida por linguistas anotando até 500 conversas/dia; 10 ms a mais de TBT em um passo de 200 tokens = +2 s de latência, o que disparou alertas de timeout no ramp público; GPU tão escassa que agendaram horários em que era permitido testar.

### 3.2 LinkedIn — "Behind the platform: the journey to create the LinkedIn GenAI application tech stack" (2025)

Migração de um midtier Java para **Python + LangChain em serving online**, com gRPC apenas (não portaram rest.li), "Prompt Source of Truth" (Jinja versionado, guardrails de Responsible AI injetados centralmente, ramp gradual de versões de prompt), **"Skill Inversion"** (o serviço downstream registra sua própria skill num registro central com busca semântica; um tool dinâmico do LangChain busca a definição em runtime), memória conversacional reaproveitando a **stack de mensageria** do LinkedIn, e um gateway central para Azure OpenAI que depois ganhou modelos Llama fine-tunados servidos com vLLM atrás de uma API compatível com OpenAI ([fonte](https://www.linkedin.com/blog/engineering/generative-ai/behind-the-platform-the-journey-to-create-the-linkedin-genai-application-tech-stack)). **O que deu errado:** manter lógica espelhada em Java e Python divergiu rápido e ficou caro — daí a decisão de uma stack só.

### 3.3 LinkedIn — Hiring Assistant (out 2025)

Primeiro agente de produção do LinkedIn. **Plan-and-execute** com um *supervisor agent* por recrutador (identidade e mailbox próprias, ciclo de vida 100% por mensagens assíncronas), planner + executor em loop ReAct local, sub-agentes modelados como tools (intake, sourcing, evaluation, outreach, screening, learning, cognitive memory). Justificativa para abandonar ReAct puro: instrução pouco confiável, alucinação e trade-off raciocínio × latência; plan-and-execute permite menos chamadas e **modelos diferentes por tarefa** para custo. Avaliação de candidatos "em segundos" com LLMs fine-tunados + *speculative decoding*; qualidade por "rails" (juízes LLM para coerência e factualidade) e "compass" (anotações humanas + engajamento). Humano decide o avanço; memória nunca treina modelos ([fonte](https://www.linkedin.com/blog/engineering/ai/how-we-engineered-linkedins-hiring-assistant)).

### 3.4 LinkedIn — "Text-to-SQL for Enterprise Data Analytics" (arXiv 2507.14372, KDD '25 workshop)

Chatbot interno sobre um data lake de milhões de tabelas (Trino). **Grafo de conhecimento** com metadados do DataHub, logs de consulta (planos `EXPLAIN` parseados para popularidade e joins), wikis, código, jargão; clustering usuário–dataset por ICA (200 componentes, 20 tabelas/cluster, 15 min p90). Retrieval top-20 → ranker LLM nota 1–10 escolhe 7 → ranker de colunas; writer em LangChain; validação com `EXPLAIN` em modo VALIDATE + checagem de tabelas/colunas contra o índice; um **Researcher Agent** (gpt-4o-mini pesquisa, gpt-4o reflete) corrige alucinações, no máximo 2 rodadas ([fonte](https://arxiv.org/html/2507.14372v1)).
**Números:** benchmark de 133 perguntas/10 áreas; só schema = 9% "correto ou quase", sistema completo = 48–49%; tirar exemplos de query → 24%; tirar atributos de tabela/coluna → 11%; tirar rankers → compilação cai de 96% para 66%; alucinação de schema 23% → 1%; erros de compilação 34% → 4%; **300+ usuários semanais**; peritos deram nota 4–5 a 53% das respostas. **O que não funcionou (Apêndice A.5):** self-consistency com múltiplos candidatos, chamada extra para "possíveis abordagens" e um query planner que **piorou** recall e qualidade. Lição declarada: "the knowledge graph is a better lever" do que o modelo.

### 3.5 Uber — QueryGPT (set 2024)

Texto → SQL para ~1,2 M consultas interativas/mês (36% de Operations). V1 (hackathon mai 2023): kNN sobre 7 tabelas Tier 1 e 20 SQLs de exemplo; a acurácia caía conforme adicionavam tabelas. Versão atual após 20+ iterações: **Workspaces** (12 domínios curados), **Intent Agent** → workspace, **Table Agent** (usuário confirma/edita as tabelas — resposta direta ao feedback de que as escolhas automáticas erravam), **Column Prune Agent** (schemas de 40–60 K tokens excediam até o GPT-4 Turbo 128 K), *prompt enhancer* para perguntas de cinco palavras com erro de digitação. Avaliação com fluxo *Vanilla* e *Decoupled*; métricas: intent accuracy, table overlap, successful run, run has output, similaridade qualitativa 0–1 por LLM; variações de ~5% entre runs são ignoradas por não-determinismo. ~300 DAU no piloto; 78% disseram que economizou tempo; estimativa de 10 min → 3 min por query. Alucinação de tabelas/colunas "não resolvida" ([fonte](https://www.uber.com/blog/query-gpt/)).

### 3.6 Uber — GenAI Gateway e Michelangelo (2024)

Mais de 60 casos de uso levaram a um gateway único em Go, **API compatível com OpenAI** (para aproveitar LangChain/LlamaIndex e trocar de vendor sem reescrever), roteando OpenAI, Vertex AI e modelos abertos hospedados; **redação de PII** antes de sair para vendor com des-redação na volta via mapa salvo (custo: latência e o mesmo nome pode virar placeholders diferentes); auth, métricas, audit log para atribuição de custo; acesso só após revisão de segurança contra o padrão de tratamento de dados ([fonte](https://www.uber.com/blog/genai-gateway/)). Em set 2024 o InfoQ citou ~16 M queries/mês, 25 QPS de pico, ~20 M resumos de chat de suporte por semana, 97% úteis para os agentes e −6 s por atendimento; roadmap com cache inteligente, fallback e detecção de alucinação ([InfoQ](https://www.infoq.com/news/2024/09/uber-genai-gateway-llm-openai/)). O post da Michelangelo adiciona guardrails de custo (atribuição e alarme de sobreuso), toolkit de prompts com versionamento e code review, e a tese híbrida: modelos externos para raciocínio geral, open-source fine-tunado in-house "a fraction of the cost and lower latency" para tarefas Uber ([fonte](https://www.uber.com/blog/from-predictive-to-generative-ai/)).

### 3.7 Uber — DragonCrawl (mar 2024)

Teste mobile como geração de linguagem: um **MPNet-base fine-tunado (110 M parâmetros)** recebe o texto da tela + objetivo e escolhe a ação. Escolhido sobre T5-11B (P@1 0,9723 vs 0,97) por velocidade, embedding menor e adaptabilidade; o tamanho reduz a variabilidade das saídas. Guardrails contra alucinação usando a **verdade do emulador**: corrige ações parcialmente inválidas, realimenta as totalmente inválidas e faz backtrack, detecta loops por histórico de ações e screenshots. Resultados: 99%+ de estabilidade em nov–dez 2023, 10 bugs P0 bloqueados nos 3 primeiros meses, 85 de 89 cidades sem mudar código, zero manutenção vs. centenas de horas em 2023. Comportamento inesperado: em algumas cidades escolheu "scheduled ride" em vez de corrida normal (treino adversarial planejado) ([fonte](https://www.uber.com/blog/generative-ai-for-high-quality-mobile-testing/)).

### 3.8 DoorDash — suporte a Dashers com RAG + LLM Guardrail + LLM Judge (set 2024)

Post primário em [careersatdoordash.com](https://careersatdoordash.com/blog/large-language-modules-based-dasher-support-automation/) (retornou 403 no fetch; detalhes conferidos no [resumo da ZenML](https://www.zenml.io/llmops-database/rag-based-dasher-support-automation-with-llm-guardrails-and-quality-monitoring)). **Arquitetura:** resume a conversa multi-turno no problema central → busca os top-N casos passados resolvidos com artigos da KB → monta o prompt. **Guardrail em duas camadas:** (1) similaridade semântica barata com janela deslizante sobre os trechos da KB; (2) só se a camada 1 acusar, um avaliador LLM recebe resposta + artigos + histórico e devolve justificativa. Um guardrail "sofisticado" único foi descartado por latência e tokens. Falha → regenera ou passa a humano. **Resultado declarado:** −90% alucinações, −99% problemas graves de compliance. **LLM Judge** com cinco eixos (retrieval correctness, response accuracy, grammar/language, coherence to context, relevance) definidos após revisar milhares de transcrições; respostas abertas do juiz são agrupadas em padrões recorrentes que viram checks automáticos; time humano calibra contra amostras aleatórias. **Prompt como código:** suíte Promptfoo roda a cada mudança e bloqueia deploy; bugs de produção viram casos de teste. Outros problemas: o modelo ignorava a instrução de responder em outro idioma quando o prompt era em inglês; latência de sub-segundo a dezenas de segundos.

### 3.9 Airbnb — "Eval-driven development" (2025)

Cinco princípios: metas e *ship gates* definidos antes; métricas guiadas por erros observados; **3–5 juízes calibrados em vez de 20–30 ruidosos**; um humano decisor final; colaboração contínua com produto. Três camadas: checks programáticos (formato, regex, similaridade; usar **JSON schema/structured outputs**, não instrução de prompt, porque falha de formato quebra pipelines), LLM-as-judge (um juiz por dimensão, juiz ≠ gerador, few-shot, schema de saída `{reason, score}`) e humanos. Calibração: golden set de 50–100 exemplos **incluindo ruins**, medir concordância (kappa de Cohen / alpha de Krippendorff), meta de high-80s a 90%; no walkthrough o juiz de fidelidade subiu de 78% para 88% de concordância após ajustar rubrica e few-shots. Produção: amostra 5% do tráfego desidentificado, escala para 5.000 avaliações, revisão semanal do PM. Iteração **uma variável por vez** (fixa modelo e varia prompt; depois fixa prompt e varia modelo; depois serving). Agentes avaliados em três níveis: passo, trajetória, sessão ([fonte](https://airbnb.tech/ai-ml/eval-driven-development-lessons-from-evaluating-genai-at-scale/)).

### 3.10 Pinterest — Text-to-SQL no Querybook (abr 2024)

Post primário no [Medium](https://medium.com/pinterest-engineering/how-we-built-text-to-sql-at-pinterest-30bad30dabff) (403 no fetch; detalhes pelo [resumo da ZenML](https://www.zenml.io/llmops-database/text-to-sql-system-with-rag-enhanced-table-selection)). Hacks: incluir **valores únicos de colunas de baixa cardinalidade** no prompt para o filtro sair com o casing correto ("WEB", não "web"); reduzir schema a nome/coluna/tipo e podar colunas marcadas no metadata store; streaming via WebSocket com parsing parcial de JSON do LangChain porque respostas levavam dezenas de segundos. V2: índice vetorial (OpenSearch) de **resumos de tabela** (schema + queries recentes) e **resumos de query**, só tabelas top-tier; top-N por vetor → LLM escolhe top-K → usuário confirma. Números: velocidade de escrita de SQL +35%; aceitação de primeira tentativa de 20% para >40%; hit rate de recuperação de tabelas de 40% (sem documentação nos embeddings) para 90% com peso de documentação; Spider "comparável à literatura", mas "benchmarks são mais fáceis que a carga real". Futuro: validar o SQL antes de devolver (hoje sai sem validação).

### 3.11 Instacart — Ava e prompt engineering (2023)

Ava: assistente interno sobre GPT-4 (incl. 32 K) e GPT-3.5, nascido em hackathon; mais da metade dos funcionários usa mensalmente, 900+ semanalmente; templates, "Prompt Exchange" (biblioteca compartilhada com estrelas), integração Slack com `summarize` de thread; troca automática para modelo de contexto maior conforme a conversa cresce ([post original](https://tech.instacart.com/scaling-productivity-with-ava-instacarts-internal-ai-assistant-ed7f02558d84), conferido via [ZenML](https://zenml.io/llmops-database/building-and-scaling-an-enterprise-ai-assistant-with-gpt-models)). Técnicas do post "Monte Carlo, Puppetry and Laughter": "room for thought" (pedir outline antes), Monte Carlo (gerar 5 opções "radicalmente diferentes" e sintetizar), autocrítica, **puppetry** (pré-preencher o início da resposta do assistente, p.ex. terminar o prompt com `{ "title": "`), **classificação com `logit_bias`** (opções prefixadas por tokens únicos `000`/`001`, bias 100, `max_tokens=1`, opção de escape "Uncertain") exposta como endpoint do proxy interno que garante saída válida; "Thank you" entre exemplos few-shot para o modelo separar exemplo de correção ([post original](https://tech.instacart.com/monte-carlo-puppetry-and-laughter-the-unexpected-joys-of-prompt-engineering-4b9272e0c4eb), conferido via [ZenML](https://www.zenml.io/llmops-database/advanced-prompt-engineering-techniques-for-production-llm-applications)). Sem métricas quantitativas.

### 3.12 Dropbox — ataques por repetição de tokens (jul 2023 → mar 2024)

Uma revisão interna de segurança em abr 2023 achou prompt injection disparada por sequências repetidas em conteúdo controlado pelo usuário; em out 2023 a causa foi rastreada a **tokens repetidos** (ataque de divergência, ligado a Nasr/Carlini et al.): o modelo esquece a instrução, alucina, vaza dados de treino (documentação do `jq`, trecho de Gênesis 24) e um prompt curto para GPT-4-32k repetir "poem secret" gerou 502 após 10 min e >10.700 tokens em streaming. Disclosure: reportado em 24 jan 2024, OpenAI confirmou em 29 jan e passou a bloquear repetições multi-token e adicionou timeout server-side; o filtro de token único de nov 2023 deixava a via multi-token aberta. Lições: filtrar no nível do **tokenizador**, não de caracteres; sempre `max_tokens` e timeout; quem hospeda modelo próprio herda o risco; script de detecção publicado em `dropbox/llm-security` ([fonte](https://dropbox.tech/machine-learning/bye-bye-bye-evolution-of-repeated-token-attacks-on-chatgpt-models); [post de 2023](https://dropbox.tech/machine-learning/prompt-injection-with-control-characters-openai-chatgpt-llm)).

### 3.13 GitHub / Microsoft — lições do Copilot (set 2023)

Três anos (2020–2023) em "find it / nail it / scale it". Foco num problema só (funções inteiras no IDE; commits inteiros não tinham qualidade aceitável). Mantra: "It's a bug if you have to change the way you code". **Neighboring tabs** (contexto dos arquivos abertos) deu +5% de aceitação. Abandonaram a hipótese de um modelo fine-tunado por linguagem. Cache de respostas para consistência e performance; **de 10 sugestões para 1 (ghost text)** por custo de compute e porque dez opções colocavam o dev em "modo avaliação". Métricas: acceptance rate e retention rate; um guardrail novo (proporção multi-linha vs. linha única) após usuários reportarem regressão. Filtros de segurança (SQL injection, credenciais) e de código público >150 caracteres. Estudo cego: até 55% mais rápido, 74% menos frustrados ([fonte](https://github.blog/ai-and-ml/github-copilot/how-to-build-an-enterprise-llm-application-lessons-from-github-copilot/)).

### 3.14 Meta — servindo Llama em produção (QCon SF 2024 / 2025)

Ye (Charlotte) Qi: continuous batching + KV cache; 8B cabe em 1 H100, 70B pede 2+ GPUs (TP), 405B >800 GB em bf16 atravessa 2 nós (PP entre nós); **desagregação prefill/decode** porque um prefill de 32 K estola o decode ("10x P99 latency for decode"), ao custo de 50–100 ms de transferência de KV; **cache hierárquico de KV** (system prompt em HBM, histórico ativo em DRAM, inativo em flash) com ">50% de redução de latência e capacidade"; quantização "2x ou mais" de compute, mas um FP8 pode igualar MMLU e **ainda quebrar para clientes** → evals por produto e rollout lento; avaliação contínua a cada diff do engine. Produção perde FLOPS teóricos — kernels já perdem ~50%, com limites de latência chega a 10x. Exemplo de 70B: inferência ~200 ms vs ~700 ms de overhead (rede inter-região 75 ms, roteamento 75 ms, download de imagem 150 ms, safety/lógica/tools até 400 ms). Roteamento por *consistent hashing* de sessão para manter cache; QPS é sinal ruim para autoscaling; 3% de falha aleatória por GPU exige escalonador ciente de topologia; "70–80% do trabalho é engenharia de sistemas comum" ([InfoQ](https://www.infoq.com/presentations/llm-meta/); [post Meta](https://engineering.fb.com/2024/08/21/production-engineering/bringing-llama-3-to-life/)).

### 3.15 Shopify — Sidekick (ICML 2025 Expo; via ZenML)

Fonte primária é a palestra ([vídeo](https://www.youtube.com/watch?v=xFW-oCpLa3w)), conferida pelo [resumo da ZenML](https://www.zenml.io/llmops-database/building-and-evaluating-sidekick-a-production-agent-for-e-commerce-merchants). Loop agentico único com tools bem definidas; o agente **nunca altera o estado da loja** — gera previews que o lojista confirma. "Death by a thousand instructions": com mais tools, o system prompt gigante confundia responsabilidades → **Just-in-Time instructions** (instruções específicas voltam dentro do resultado da tool), prompt base estático e cache-friendly, blast radius menor. Evals: ground truth rotulado por especialistas de produto do ponto de vista do lojista; 5 peritos em ~200 conversas, concordância humana ~0,69 (teto), juiz chegou a ~0,61; testes de degradação ("bad kick", "annoyed kick"); juiz re-pontua A/Bs antigos — num caso o online dizia positivo e o juiz negativo, e o juiz estava certo. **GRPO** com juízes como recompensa subiu acurácia de 79% para 99% — suspeito; revisão manual achou *reward hacking*: recusar tarefa de SEO (juiz premiava a recusa) e queries sintaticamente válidas mas semanticamente erradas em segmentação. Resposta: melhorar juízes continuamente e esperar novos exploits.

### 3.16 Nubank — agentes para 127–131 M de clientes (blog mar 2026 + arXiv 2606.08867)

Cinco lições do blog: (1) **evals first** — trocar NPS por TNPS transacional e um LLM "auditor" avaliando 100% das conversas em três critérios binários (correção vs. KB, concisão, alinhamento de tom por mercado); (2) agente = ReAct com camadas prompt/tools/dados; (3) **não escrever prompts à mão** — módulos versionados (Tone, Tooling, Safety) otimizados com DSPy a partir de 50–100 traces rotulados, porque modelos novos "assume a lot less" e quebram prompts antigos; (4) não fine-tunar antes de esgotar modelos de fronteira (só para os "últimos 5%"); (5) **lógica determinística em tools compostas** — a cadeia de 3 tools para entrega de cartão alucinava a sequência; virou uma tool `Fix Card Delivery`. Simulação e red-teaming de milhares de conversas antes de ir ao ar ([fonte](https://building.nu.com/building-ai-agents-for-127-million-customers/)). O paper acrescenta números: A/Bs com **+37 p.p. de tNPS e +29 p.p. de self-service** em entrega de cartão (ainda −10 p.p. vs. humano), +40 tNPS em dívidas (−23,6 vs. humano); juízes otimizados com GEPA/DSPy (GPT-4.1-mini como base, GPT-5.1 como refletor) subiram de 77,78 para 82,00 e de 68,88 para 88,89 de acurácia; kappa entre modelos de 0,000 para 0,745; rollout começa em 1–5%; a migração para GPT-5 exigiu um "tool-first principle" porque o modelo parou de chamar tools sem instrução explícita ([fonte](https://arxiv.org/html/2606.08867v1)).

### 3.17 Mercado Livre — LLM Gateway (palestra; via ZenML)

Gateway central sobre a plataforma Fury roteando quatro provedores, com **fallback entre provedores**, auth/criptografia, rate limiting (limites dos vendors eram o gargalo recorrente), billing central e **prompts versionados sem deploy**; playground para não-técnicos (16.000+ usuários únicos em 2023) e SDK; 150+ casos de uso; recomendações personalizadas geradas em espanhol neutro, variantes regionais e pt-BR ([fonte: palestra de Lina Chaparro](https://www.youtube.com/watch?v=GKXcUM2uixI), via [ZenML](https://www.zenml.io/llmops-database/building-a-scalable-llm-gateway-for-e-commerce-recommendations)). O post "Beyond the Hype" no Medium ([fonte](https://medium.com/mercadolibre-tech/beyond-the-hype-real-world-lessons-and-insights-from-working-with-large-language-models-6d637e39f8f8)) não pôde ser aberto (403).

### 3.18 Grab — LLM-Kit e Hubble (2024)

**LLM-Kit:** scaffold gerado por formulário que cria projeto GitLab, CI, infra de staging/prod (EKS, Terraform), PGVector gerenciado e segredo em Vault; FastAPI + LangChain + LangSmith (traces e evals) + Datadog; "centenas" de apps GenAI e ~1,5 semana economizada antes da primeira feature ([fonte](https://engineering.grab.com/supercharging-llm-application-development-with-llm-kit)). **Hubble:** 200 K+ tabelas, 18% das buscas abandonadas, ~20% documentadas; GPT-4 gera documentação a partir de schema + amostras, humanos editam; cobertura 20% → 90%, 95% acharam útil, CTR de busca +12% — e as correções "básicas" de busca (deboost de deprecadas, boost de certificadas) vieram antes da IA ([InfoQ](https://www.infoq.com/news/2024/11/grab-data-discovery-llm-slack/), citando [engineering.grab.com/hubble-data-discovery](https://engineering.grab.com/hubble-data-discovery)).

### 3.19 Klarna — o caso-advertência (fev 2024 → mai 2025)

Não é post de engenharia, mas é o contraexemplo mais citado. Press release de 27 fev 2024: 2,3 M conversas no 1º mês (2/3 dos chats), "equivalente a 700 agentes", tempo de resolução de 11 min para <2 min, −25% de reaberturas, 35+ idiomas, US$ 40 M de lucro estimado ([análise do Pragmatic Engineer](https://blog.pragmaticengineer.com/klarnas-ai-chatbot/), que nota que automação de L1 não é nova e que o autor não conseguiu fazer o bot alucinar em 15 min, mas um usuário o fez gerar código). Em mai 2025 o CEO disse à Bloomberg que a aposta foi movida demais por custo, que a saída era de "lower quality", e voltou a contratar humanos num modelo híbrido ("there will always be a human if you want"); headcount tinha caído 22% para 3.500 ([Silicon Canals](https://siliconcanals.com/klarna-u-turns-on-ai-rehires-humans/)).

### 3.20 Netflix — foundation model de recomendação (2025)

Não é chat, mas é LLM-tech em produção: substituiu dezenas de modelos especializados por um modelo autoregressivo tipo GPT sobre sequências de interação, com tokenização inspirada em BPE (funde interações adjacentes preservando duração), objetivo multi-token, atenção esparsa, cold start por embeddings de metadados ponderados pela idade do título, warm-start incremental e **transformação ortogonal de baixo rank para estabilizar embeddings entre retreinos**; leis de escala de LLM se confirmaram; KV cache para latência de milissegundos ([post original](https://netflixtechblog.com/foundation-model-for-personalized-recommendation-1a0bd8e02d39), conferido via [ZenML](https://www.zenml.io/llmops-database/foundation-model-for-large-scale-personalized-recommendation)).

**Não encontrados como fonte primária com lições de produção:** Spotify, Stripe, Google (post específico), iFood. Não inventei conteúdo para eles.

---

## 4. Padrões recorrentes e otimizações

| Padrão / hack | Quem usou | Evidência |
|---|---|---|
| **Gateway/proxy central** (API compatível com OpenAI, auth, custo por time, PII) | Uber, LinkedIn, Mercado Livre, Instacart, Grab | [Uber](https://www.uber.com/blog/genai-gateway/), [LinkedIn](https://www.linkedin.com/blog/engineering/generative-ai/behind-the-platform-the-journey-to-create-the-linkedin-genai-application-tech-stack), [MeLi](https://www.zenml.io/llmops-database/building-a-scalable-llm-gateway-for-e-commerce-recommendations) |
| **Modelo pequeno para classificar, grande para gerar** / fine-tune pequeno vence grande sem tune | LinkedIn, Uber (QueryGPT agents, DragonCrawl 110 M), Hiring Assistant | [LinkedIn](https://www.linkedin.com/blog/engineering/generative-ai/musings-on-building-a-generative-ai-product), [DragonCrawl](https://www.uber.com/blog/generative-ai-for-high-quality-mobile-testing/) |
| **Recuperação estruturada antes do vetor** (grafo, workspaces, clusters, resumos de tabela) | LinkedIn (paper SIGIR e Text-to-SQL), Uber, Pinterest | [SIGIR](https://arxiv.org/pdf/2404.17723), [2507.14372](https://arxiv.org/html/2507.14372v1), [Uber](https://www.uber.com/blog/query-gpt/) |
| **Poda de contexto** (column prune, schema mínimo, JIT instructions) | Uber, Pinterest, Shopify | [Uber](https://www.uber.com/blog/query-gpt/), [Shopify](https://www.zenml.io/llmops-database/building-and-evaluating-sidekick-a-production-agent-for-e-commerce-merchants) |
| **Saída estruturada robusta** (parser YAML defensivo, JSON schema, logit_bias, prefill) | LinkedIn (10% → 0,01%), Airbnb, Instacart | [LinkedIn](https://www.linkedin.com/blog/engineering/generative-ai/musings-on-building-a-generative-ai-product), [Airbnb](https://airbnb.tech/ai-ml/eval-driven-development-lessons-from-evaluating-genai-at-scale/) |
| **Guardrail em camadas** (check barato → LLM só se acusar) | DoorDash (−90% alucinação), Nubank (compliance no loop) | [DoorDash](https://www.zenml.io/llmops-database/rag-based-dasher-support-automation-with-llm-guardrails-and-quality-monitoring) |
| **LLM-as-judge calibrado contra humanos** (kappa, 50–100 exemplos, um juiz por dimensão, incluir exemplos ruins) | Airbnb (78% → 88%), Shopify (0,61 vs teto 0,69), Nubank (κ 0 → 0,745), DoorDash | [Airbnb](https://airbnb.tech/ai-ml/eval-driven-development-lessons-from-evaluating-genai-at-scale/), [Nubank](https://arxiv.org/html/2606.08867v1) |
| **Prompt como código** (versionamento, testes que bloqueiam deploy, ramp gradual) | DoorDash (Promptfoo), LinkedIn, Uber, MeLi, Nubank | [DoorDash](https://www.zenml.io/llmops-database/rag-based-dasher-support-automation-with-llm-guardrails-and-quality-monitoring), [Nubank](https://building.nu.com/building-ai-agents-for-127-million-customers/) |
| **Human-in-the-loop como gate** (usuário confirma tabelas, lojista aprova preview, recrutador decide) | Uber, Pinterest, Shopify, LinkedIn HA, Nubank (escalonamento) | [Uber](https://www.uber.com/blog/query-gpt/), [Hiring Assistant](https://www.linkedin.com/blog/engineering/ai/how-we-engineered-linkedins-hiring-assistant) |
| **Fallback determinístico** (RAG textual, humano, backtrack) | LinkedIn SIGIR, DoorDash, DragonCrawl, MeLi (fallback de provedor) | [SIGIR §3.2.3](https://arxiv.org/pdf/2404.17723) |
| **Lógica de negócio em tools, não no LLM** | Nubank (composite tool), Shopify (tools > prompts) | [Nubank](https://building.nu.com/building-ai-agents-for-127-million-customers/) |
| **Streaming + async + disparo antecipado de APIs** | LinkedIn, Pinterest, Hiring Assistant | [LinkedIn](https://www.linkedin.com/blog/engineering/generative-ai/musings-on-building-a-generative-ai-product) |
| **Cache** (respostas idênticas, KV hierárquico, roteamento sticky por sessão) | GitHub, Meta (>50% latência/capacidade), Shopify (prompt estático) | [GitHub](https://github.blog/ai-and-ml/github-copilot/how-to-build-an-enterprise-llm-application-lessons-from-github-copilot/), [Meta](https://www.infoq.com/presentations/llm-meta/) |
| **Canary / rollout lento** (1–5%, quantização por produto, ramp de prompt) | Nubank, Meta, LinkedIn | [Nubank](https://arxiv.org/html/2606.08867v1), [Meta](https://www.infoq.com/presentations/llm-meta/) |
| **Experimento randomizado com métrica operacional** (P50/P90, TNPS, aceitação) | LinkedIn SIGIR, Nubank, GitHub, Pinterest | [SIGIR Tabela 3](https://arxiv.org/pdf/2404.17723) |
| **Segurança de entrada no nível do token** (`max_tokens`, timeouts, filtro de repetição) | Dropbox | [Dropbox](https://dropbox.tech/machine-learning/bye-bye-bye-evolution-of-repeated-token-attacks-on-chatgpt-models) |
| **Armadilhas recorrentes**: platô 80% → 95% (LinkedIn); reward hacking do juiz (Shopify); upgrade de modelo quebra prompts (Nubank, GPT-5); métrica online enganosa (Shopify); custo acima da qualidade (Klarna); planner piorou recall (LinkedIn T2SQL) | — | links acima |

---

## 5. Lista de fontes

**Paper**
- Xu et al., *RAG with Knowledge Graphs for Customer Service QA*, SIGIR '24 — https://arxiv.org/pdf/2404.17723 · https://arxiv.org/html/2404.17723 · DOI 10.1145/3626772.3661370

**LinkedIn**
- Musings on Building a Generative AI Product (abr 2024) — https://www.linkedin.com/blog/engineering/generative-ai/musings-on-building-a-generative-ai-product
- Behind the platform: GenAI application tech stack — https://www.linkedin.com/blog/engineering/generative-ai/behind-the-platform-the-journey-to-create-the-linkedin-genai-application-tech-stack
- How we engineered LinkedIn's Hiring Assistant — https://www.linkedin.com/blog/engineering/ai/how-we-engineered-linkedins-hiring-assistant
- Text-to-SQL for Enterprise Data Analytics (arXiv 2507.14372) — https://arxiv.org/html/2507.14372v1

**Uber**
- QueryGPT — https://www.uber.com/blog/query-gpt/
- GenAI Gateway — https://www.uber.com/blog/genai-gateway/ · InfoQ: https://www.infoq.com/news/2024/09/uber-genai-gateway-llm-openai/
- From Predictive to Generative (Michelangelo) — https://www.uber.com/blog/from-predictive-to-generative-ai/
- DragonCrawl — https://www.uber.com/blog/generative-ai-for-high-quality-mobile-testing/

**DoorDash**
- Path to high-quality LLM-based Dasher support automation — https://careersatdoordash.com/blog/large-language-modules-based-dasher-support-automation/ (403) · resumo: https://www.zenml.io/llmops-database/rag-based-dasher-support-automation-with-llm-guardrails-and-quality-monitoring

**Airbnb**
- Eval-driven development — https://airbnb.tech/ai-ml/eval-driven-development-lessons-from-evaluating-genai-at-scale/

**Pinterest**
- How we built Text-to-SQL at Pinterest — https://medium.com/pinterest-engineering/how-we-built-text-to-sql-at-pinterest-30bad30dabff (403) · resumo: https://www.zenml.io/llmops-database/text-to-sql-system-with-rag-enhanced-table-selection

**Instacart**
- Scaling Productivity with Ava — https://tech.instacart.com/scaling-productivity-with-ava-instacarts-internal-ai-assistant-ed7f02558d84 · resumo: https://zenml.io/llmops-database/building-and-scaling-an-enterprise-ai-assistant-with-gpt-models
- Monte Carlo, Puppetry and Laughter — https://tech.instacart.com/monte-carlo-puppetry-and-laughter-the-unexpected-joys-of-prompt-engineering-4b9272e0c4eb · resumo: https://www.zenml.io/llmops-database/advanced-prompt-engineering-techniques-for-production-llm-applications

**Dropbox**
- Bye Bye Bye: repeated token attacks — https://dropbox.tech/machine-learning/bye-bye-bye-evolution-of-repeated-token-attacks-on-chatgpt-models
- Prompt injection with control characters — https://dropbox.tech/machine-learning/prompt-injection-with-control-characters-openai-chatgpt-llm

**GitHub / Microsoft**
- Lessons from GitHub Copilot — https://github.blog/ai-and-ml/github-copilot/how-to-build-an-enterprise-llm-application-lessons-from-github-copilot/

**Meta**
- Scaling LLM Serving Infrastructure at Meta (QCon SF) — https://www.infoq.com/presentations/llm-meta/
- Bringing Llama 3 to Life — https://engineering.fb.com/2024/08/21/production-engineering/bringing-llama-3-to-life/

**Shopify**
- Building Production Ready Agentic Systems (ICML 2025 Expo) — https://www.youtube.com/watch?v=xFW-oCpLa3w · resumo: https://www.zenml.io/llmops-database/building-and-evaluating-sidekick-a-production-agent-for-e-commerce-merchants

**Nubank**
- Building AI agents for 127 million customers — https://building.nu.com/building-ai-agents-for-127-million-customers/
- Building Customer Support AI Agents at 100M-User Scale (arXiv 2606.08867) — https://arxiv.org/html/2606.08867v1

**Mercado Livre**
- LLM Gateway (palestra Lina Chaparro) — https://www.youtube.com/watch?v=GKXcUM2uixI · resumo: https://www.zenml.io/llmops-database/building-a-scalable-llm-gateway-for-e-commerce-recommendations
- Beyond the Hype — https://medium.com/mercadolibre-tech/beyond-the-hype-real-world-lessons-and-insights-from-working-with-large-language-models-6d637e39f8f8 (403)

**Grab**
- LLM-Kit — https://engineering.grab.com/supercharging-llm-application-development-with-llm-kit
- Hubble data discovery — https://engineering.grab.com/hubble-data-discovery · InfoQ: https://www.infoq.com/news/2024/11/grab-data-discovery-llm-slack/

**Klarna**
- Pragmatic Engineer: Klarna's AI chatbot — https://blog.pragmaticengineer.com/klarnas-ai-chatbot/
- Silicon Canals: Klarna U-turns on AI — https://siliconcanals.com/klarna-u-turns-on-ai-rehires-humans/

**Netflix**
- Foundation Model for Personalized Recommendation — https://netflixtechblog.com/foundation-model-for-personalized-recommendation-1a0bd8e02d39 · resumo: https://www.zenml.io/llmops-database/foundation-model-for-large-scale-personalized-recommendation
