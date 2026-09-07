# Diagramas

Diagramas SVG escritos à mão (não é Mermaid — cada caixa/seta tem coordenada calculada), no estilo usado na palestra sobre o RAG do chat público.

## Arquivos

| Arquivo | O que mostra |
|---|---|
| `rag-indexacao-perfil.svg` | Indexação: campo público salvo → texto corrido → chunks pai/filho → embedding 768d → Postgres (pgvector + tsvector). Código: `ContentChangedEventListener`, `ChunkingService`, `EmbeddingService`. |
| `rag-pipeline-hibrido-rrf-rerank.svg` | Query time (versão v1.19.0 / spec int-012): pergunta → via léxica (BM25) ∥ via semântica (pgvector) → fusão RRF → re-rank LLM → contexto no system prompt. Código: `RagService.retrieveHybrid`, `HybridRetrievalService`, `ReRankingService`. |

Os estilos estão embutidos em cada arquivo — abrem standalone no navegador e importam direto em slides (Google Slides / PowerPoint aceitam SVG; se precisar de PNG, abrir no navegador e exportar, ou `npx svgexport arquivo.svg saida.png 2x`).

## Convenções (para gerar novos no mesmo padrão)

Pedir ao Claude: *"crie um diagrama SVG no padrão de `docs/diagrams/`"*. As regras:

- **Canvas**: `viewBox="0 0 680 H"` (largura fixa 680; altura = último elemento + ~20px). Área útil: x=40..640.
- **Tipografia**: só 2 tamanhos — título de caixa 14px medium (classe `th`), subtítulo/descrição 12px (classe `ts`). Subtítulo ≤ 5 palavras. Sentence case.
- **Caixas**: `rect` com `rx="4"`, altura 54; título em y+22, subtítulo em y+40, `text-anchor="middle"`. Largura mínima: `chars_do_maior_texto × 8 + 24`.
- **Cores** (encodam significado, não sequência — máx. 2–3 ramps + neutro):
  - Neutro/estrutural: fill `#FFFFFF`, stroke `#B4B2A9` (classe `box`)
  - Roxo (semântico/embedding): fill `#EEEDFE`, stroke `#534AB7`, título `#3C3489`
  - Teal (léxico/keyword): fill `#E1F5EE`, stroke `#0F6E56`, título `#085041`
  - Coral (etapa com LLM ativo): fill `#FAECE7`, stroke `#993C1D`, título `#712B13`
  - Texto em fundo colorido usa sempre tom escuro do MESMO ramp (nunca preto).
- **Setas**: linha 1.5px cinza `#5F5E5A`, `fill="none"`, marker chevron aberto (ver `<defs>` nos arquivos). Sem rótulo em seta — o significado vai no subtítulo da caixa. Seta nunca atravessa caixa (desviar com path em L).
- **Proibido**: gradientes, sombras, ícones dentro de caixa, texto rotacionado, mais de 4 caixas por linha.
