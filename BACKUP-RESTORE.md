# BACKUP-RESTORE — InterviewMe

Como este sistema é salvo e como se restaura, item por item. Validado por drill real em
2026-09-27 (**APROVADO 15/15** no PROD).

> **Resumo em uma linha:** o código está no git, mas **o git não basta** — os CSVs de seed
> são ignorados e sem eles o Liquibase derruba o app no boot.

---

## O que precisa de backup

| Item | Tipo | Como | Tamanho |
|---|---|---|---|
| Banco PROD `interview_me` | Postgres 18 + pgvector | `pg_dump -Fc` | **10,6 MB** |
| Banco DEV `interview_me` | idem | `pg_dump -Fc` | **7,0 MB** |
| **`src/sboot/src/main/resources/db/data/`** | 3 CSVs do GeoNames | `tar` + `zstd` | **1,0 MB** |
| `src/.env` (PROD) e `src/others/docker/.env` (DEV) | segredos | cifrar com `age` | ~4 KB |
| `commit.txt` + `version.txt` | metadado | pra reproduzir a imagem | ~50 B |

## O que NÃO precisa

| Item | Por quê |
|---|---|
| Código | está em `git@github.com:FG-Tech-Consultant/interview-me.git` |
| Imagem Docker | **rebuildável** do commit gravado — ver abaixo |
| Volume do grafo LadybugDB | reconstruído no boot; não há dado exclusivo |
| `node_modules`, `build/`, `dist/` | reconstrutíveis |
| Modelos do Ollama | re-puxáveis, **mas comparar o digest** (ver Armadilhas) |

---

## 🚨 O que quase todo mundo erra: os CSVs de seed

`src/sboot/src/main/resources/db/data/` está coberto pela regra `data/` do `src/.gitignore`.
Os três CSVs (`countries.csv`, `admin1.csv`, `cities15000.csv`, 2,7 MB) **nunca foram
commitados** — existem só como arquivos locais.

O Liquibase precisa **ler o CSV para recalcular o checksum** do changeset `loadData`, mesmo
quando o changeset **já está aplicado**. Sem o arquivo:

```
liquibase.exception.UnexpectedLiquibaseException:
  java.io.FileNotFoundException: The file db/data/geo/countries.csv was not found
```

E o sintoma engana: o `bootJar` **passa**, a imagem **builda**, o `docker compose up`
**retorna sucesso**. Só o boot falha, e a exceção aponta para o Liquibase, não para o
`.gitignore`.

**Por isso os CSVs vão no backup** (`seed-data.tar.zst`) e o drill verifica que eles estão
**dentro do jar** da imagem, não apenas que a imagem existe.

> Correção definitiva pendente: estreitar a regra `data/` no `.gitignore` e versionar os
> CSVs — são 2,7 MB de dado público do GeoNames, sem PII.

---

## Como reproduzir a versão

A imagem é **build local**, não vem de registry. Reproduz-se do git **desde que**:

```bash
# 1. o commit exato que gerou o dump
git checkout $(cat commit.txt)

# 2. restaurar o seed DO BACKUP (o git nao tem)
zstd -dq -c seed-data.tar.zst | tar xf - -C src/sboot/src/main/resources/db

# 3. buildar a versao exata
cd src && rm -rf sboot/build/libs/*     # evita jar-mix
bash buildImage.sh $(cat version.txt)

# 4. conferir que o seed entrou no jar
unzip -l sboot/build/libs/sboot-$(cat version.txt).jar | grep -c db/data/geo   # >= 1
```

**A versão tem de coincidir com a que gerou o dump.** Se a imagem estiver à frente, o
Liquibase aplica changeset no boot — e aí o restore não é fiel, é upgrade.

Alternativa: `docker save` da imagem (+918 MB por snapshot). Rebuildar é mais barato e está
validado.

---

## Como restaurar

```bash
# banco
docker run -d --name im-db -e POSTGRES_PASSWORD=x -e POSTGRES_DB=interview_me pgvector/pgvector:pg18
docker exec im-db psql -U postgres -d interview_me -c 'CREATE EXTENSION IF NOT EXISTS vector'
docker cp db.dump im-db:/tmp/ && docker exec im-db pg_restore -U postgres -d interview_me --clean --if-exists /tmp/db.dump
```

> ⚠️ **`--no-owner` é seguro aqui** porque o app conecta como `postgres`. **Não** copie essa
> flag para o fhmentor, que conecta como `fhmentor_app`.

Conferir por **contagem exata**, nunca por `n_live_tup` (é estimativa de autovacuum e fica
obsoleta):

```sql
SELECT relname||'|'||(xpath('/row/c/text()', query_to_xml(
  format('select count(*) as c from %I.%I', schemaname, relname), false, true, '')))[1]::text::bigint
FROM pg_stat_user_tables ORDER BY relname;
```

Baseline de 2026-09-27: **PROD 60 tabelas / 42.702 linhas / 171 changesets** ·
**DEV 60 tabelas / 47.346 linhas / 171 changesets**.

---

## Smoke test — o que provar depois do restore

| Camada | Verificação |
|---|---|
| Integridade | `sha256sum -c MANIFEST.sha256` |
| Banco | contagem exata idêntica + `databasechangelog` com o mesmo total |
| Liquibase | **zero changeset aplicado** no boot (se aplicar, imagem ≠ dump) |
| Aplicação | `components.db.status == UP` no `/actuator/health` |
| Versão | `/actuator/info` devolve a mesma de `version.txt` |
| **Canário** | `/p/fhgomes` responde 200 **e** `/api/public/profiles/fhgomes` devolve `fullName` |

> ⚠️ **Não exija `/actuator/health` = 200.** O drill aponta o LLM para endereço morto de
> propósito, então o componente `llm` fica DOWN e o status geral vira 503. Isso é correto —
> o que importa é o componente `db`.

Drill automatizado: `/var/opt/workspaces/infra/scripts/restore-drill.sh interviewme-prod <data>`

---

## Armadilhas registradas

| Armadilha | Como aparece |
|---|---|
| CSVs de seed gitignored | `FileNotFoundException` no Liquibase, em crash-loop |
| Imagem à frente do dump | Liquibase aplica changeset no boot: é upgrade, não restore |
| `pgvector:pg18` é **tag flutuante** no compose | pode trazer versão diferente entre hosts |
| `nomic-embed-text:latest` | revisão nova gera embeddings incompatíveis com os vetores já no pgvector — **sem erro no log**, só a busca piora |
| Validar com `n_live_tup` | acusa divergência falsa entre hosts idênticos |
| `build/libs` com jar de outra versão | risco de empacotar a errada (o incidente v1.58.0) |

## Referências

- Plano e itens: `/var/opt/workspaces/infra/docs/{cross-backup-plan,backup-items}.md`
- Checklist do drill: `/var/opt/workspaces/infra/docs/restore-drill-checklist.md`
- Parecer da última execução: `/var/backups/drills/2026-09-27-interviewme-prod.md`

## Backup automático (desde 2026-09-28)

Gerado **todo dia às 00:00 UTC** no Contabo por `/var/backups/bin/gerar-todos.sh`
(`backup-local.timer`), em `/var/backups/local/<AAAA-MM-DD>/interviewme-prod/`, com `MANIFEST.sha256`.
Copiado para São Paulo às 02:00 UTC em `/var/backups/cross/contabo/<data>/interviewme-prod/`.
**Retenção: 7 diários**, nos dois hosts. Data sempre em UTC.

- Passou/falhou: `sudo jq . /var/backups/local/$(date -u +%F)/STATUS.json` (falha → alerta no Discord)
- Reprocessar só este app: `sudo /var/backups/bin/gerar-todos.sh interviewme-prod`
- Scripts (fonte): `/var/opt/workspaces/infra/scripts/backup/` (README lá) · operação: `infra/docs/ONDE-PARAMOS.md`
- DEV: mesmo esquema em `interviewme-dev/`. `version.txt` = tag da **imagem em execução** (a que gerou o dump), `version-repo.txt` = `gradle.properties`.

## Usuário de execução: tudo roda como `unando` (1001:1001) — 2026-09-28

Desde 2026-09-28 **todo container do InterviewMe no Contabo roda como uid 1001 / gid 1001**
(`unando`), via `user: "1001:1001"` no `docker-compose.override.yml` **local** (gitignored).
Imagens **não** foram rebuildadas.

- PROD `src/docker-compose.override.yml`: `app`, `db`.
- DEV `src/others/docker/docker-compose.override.yml`: `interview-me-app`, `interview-me-db`.
- Dono dos dados (`1001:1001`): volumes `interview-me-prj_interview-me-prod-{pg-data,graph-data}`
  e `docker_interview-me-dev-{pg-data,graph-data}`.

**Regra de restore:** depois de restaurar um volume (pg_restore em volume novo, `tar` de
volume), **antes de subir o container**:

```bash
sudo chown -R 1001:1001 /var/lib/docker/volumes/<vol>/_data
```

Sem isso o Postgres recusa (`data directory has wrong ownership`) e o app dá `Permission denied`
no volume do grafo.

⚠️ O `docker run ... pgvector/pgvector:pg18` da seção "Como restaurar" **sem `--user 1001:1001`**
roda como 999 e grava arquivos 999 — serve para o drill descartável, **não** para repor o volume
de PROD. Drill pelo compose: **sempre incluir o override**
(`docker compose -f docker-compose.yml -f docker-compose.override.yml`).
