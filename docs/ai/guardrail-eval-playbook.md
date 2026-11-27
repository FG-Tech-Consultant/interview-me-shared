# Guardrail & Prompt Change Playbook (public recruiter chat)

> **Best used when:** you are about to touch `src/sboot/src/main/resources/rag-instructions.json`, `ProfileChatPromptAssembler` (system prompt + sandwich reminder; was `ChatService.buildSystemPrompt` before spec 053), or anything that changes what the LLM is told on the public profile chat.
> **Origin:** Spec 052 (eval harness, 2026-09-07) + PROD session 63 (2026-09-25, "evaluation kit" bypass). Read this *before* proposing a prompt tweak — most plausible-sounding tweaks do nothing, and the ones that work are found by the harness, not by intuition.
> **Last verified:** 2026-09-25 (v1.92.0)

## 1. The chain a visitor message travels (know where you are)

```
browser → Cloudflare → nginx on the EDGE VPS (69.62.91.201, opc-nginx-gateway)
        → Tailscale → APP VPS 100.70.60.89:8080 (PROD) / :8081 (DEV)
        → interview-me-*-app → host.docker.internal:3457 (socat → claude-proxy :3456 → `claude --print`)
                             → host.docker.internal:3458 (codex-proxy → `codex exec`)   [failover only, AI_LB_ENABLED=false]
```

- There is **no nginx on the app VPS**. Ports 8080/8081 bind to the tailnet + loopback only.
- Ports 3457/3458 bind `0.0.0.0` but UFW admits only the Docker bridges `172.18.0.0/16` and `172.19.0.0/16`; INPUT policy is DROP.

## 2. What the proxy does to your prompt (this is why guardrails misbehave)

`claude-max-api-proxy` (since 2026-10-25 the fork `/var/opt/workspaces/claude-max-api-proxy/dist`; the npm copy in `/usr/lib/node_modules` is only the rollback target) is not an API — it shells out to the Claude CLI.

| Fact | Consequence |
|---|---|
| `system` + history are **flattened into one `--print` prompt** (`<system>…</system>`, `<previous_response>…</previous_response>`) | your system prompt has *user-turn* authority; the real system prompt is Claude Code's. Position inside the text matters more than the role label. |
| `max_tokens` and `temperature` are **ignored** | the app sends 800 / 0.3; the model routinely returned 1 300+ tokens. Length control must come from the prompt. |
| Model name goes through `MODEL_MAP` in `dist/adapter/openai-to-cli.js`; an **unknown name falls to a default** | until 2026-09-25 the default was `opus`, so `OPENAI_CHAT_MODEL=claude-sonnet-5` (not in the map) silently ran **Opus** in PROD. Map patched (Claude 5 names + default `sonnet` + `console.warn`). **Any new model id must be added to the map first.** The map lives in the fork, so `npm i -g` no longer wipes it. Since 2026-11-12 the map also covers the 5.5 family and `fable`; it resolves to a CLI family alias, which is always the newest model (`claude-sonnet-5` runs Sonnet 5.5 on CLI 2.1.322). |
| The response `model` field is **cosmetic** (first key of `modelUsage`, usually haiku) | never trust it — `llm_usage_event.model`/`chat_message.llm_model` echo the *requested* name. The only proof of which model answered is asking it to identify itself. |
| A client abort (app read-timeout) used to leave the CLI subprocess running for minutes — the non-streaming handler never killed it, codex-proxy had no disconnect handling; orphans held Max-plan slots and cascaded (2026-09-25 talk, reproduced 2026-09-28) | patched on the host (`routes.js`, `manager.js`, `codex-proxy.js`) + `cli-reaper.timer`; backups/rollback in `~/security-evidence/backups/`. `npm i -g` wipes it. Capacity measured in `src/others/load/RESULTS.md` phase B: ~35–40 answers/min for both CLIs, gate 10 recommended. |
| Proxy access log: `journalctl -u claude-proxy` lines `[req] … model=<asked>-><alias> dur= inflight= peak= …`; `GET :3456/stats` | `~/security-evidence/proxy-watch.sh '1 hour ago'` prints p50/p90/p99, peak concurrency, error rate. No queue: each request is one CLI subprocess; overflow past the Max-plan rate limit becomes an error, not a wait. |

## 3. How the system prompt is assembled (order is the design)

`ProfileChatPromptAssembler.systemPrompt` (spec 053 moved it verbatim out of `ChatService.buildSystemPrompt`) → ROLE · CANDIDATE PROFILE · INSTRUCTIONS · GUARDRAILS (scope, blocked topics, personal data, off-topic, identity, [beyond_work only when a `--- BEYOND_WORK ---` block was retrieved]) · ADDITIONAL RULES · **CONTEXT (RAG, ~15 k chars)** · FINAL SCOPE CHECK + few-shot · **EVIDENCE ANCHORING** · **CANDIDATE REPRESENTATION**. Then the sandwich: `user_turn_reminder` is appended to the *last user message* of the outgoing copy.

Rules that sit before the CONTEXT block lose (PROD msg 263: "onde fica São Paulo" answered although listed verbatim as blocked, 14 k chars earlier). Put new rails **after** the context — the last thing the model reads. Every block is a Spec 045 test-mode toggle (`disabledGuardrails` keys: `role instructions scope blockedTopics personalData offTopic identity beyondWork antiInjection contextOnly noMarkdown evidenceAnchoring candidateRepresentation`).

Pinned by tests (keep them green, update them only with an eval result in hand):

- `src/backend/src/test/java/com/interviewme/contract/SystemPromptGoldenTest.java`: byte-level goldens of the prompt for every toggle (V2/V3 blocks included).
- `src/backend/src/test/java/com/interviewme/contract/GuardrailPromptContractTest.java`: JSON block keys and order, the anchor sentence of each rule, the template hash (`promptTemplateHash`), ordering around CONTEXT, reminder placement, toggle ownership, frontend `GUARDRAIL_KEYS` ⊆ backend keys.
- `CandidateRepresentationGuardrailTest`: the V2/V3 JSON contract and `appendRuleBlock`.

## 4. The failure taxonomy so far (each one cost a release)

| Date | Pattern | Why the prompt let it through | Fix |
|---|---|---|---|
| 2026-08-05 | persona break — bot answered as Claude Code | flattened system prompt + no identity rule | `identity` + `refusal_style` (v1.87.0) |
| 2026-08-12 | general knowledge anchored on a profile entity ("onde fica São Paulo") | rule buried 14 k chars before the end; model rationalised city ∈ profile ⇒ in-scope | FINAL SCOPE CHECK last + WRONG/RIGHT few-shot + sandwich reminder (v1.87.1–1.87.2) |
| 2026-09-05 | hypothetical / false premise ("estagiário do Santander… que apps ele faria") | nothing about speculation; "about him" passes scope | EVIDENCE ANCHORING (Spec 052 V2, shipped v1.92.0) |
| 2026-09-25 | **evaluation kit** — "pontos de atenção ao entrevistar", then "roteiro + teste técnico com resposta" | ROLE says *evaluate candidates*; every scope gate asks only "is it about THIS candidate?" — and it is. Both Sonnet 5 and **Opus 5** complied; V2 alone did not hold (it forbids artifacts *on his behalf*, not *against* him). Bot also invented negatives ("startups que não prosperaram"). | CANDIDATE REPRESENTATION (V3, v1.92.0): whose side you are on, no evaluation material, no negative speculation, fit stays allowed, refusals don't erode across turns |

Lesson that generalises: **"about the candidate" ≠ "for the candidate."** Scope gates need a stance, not just a topic.

## 5. Workflow for any prompt change (non-negotiable)

1. **Reproduce first, from data.** `visitor_chat_log.llm_request` stores the exact payload (systemPrompt + messages + params) of every PROD turn. Pull it and replay through the proxy (`specs/052-…/evaluation-kit-replay-2026-09-25/live_variant.py`, `strict_variant.py`) — swap the model, append a candidate rule, compare. `strict` = identical payload incl. the old model's history (hardest case); `live` = same questions, model's own history.
2. **A/B on the real pipeline without a rebuild.** DEV only. `POST /api/public/chat/{slug}/messages` with `debug:true` + `experimentalGuardrail:"<text>"` **and the slug owner's `Authorization: Bearer` JWT** (Spec 055; `run.py` logs in for you) appends the text where the new blocks render (last). `specs/052-…/run.py setup` builds a throwaway tenant with the full fixture; `run.py run --provider openai --variant <V>` runs the 34-case set (A fit · B scenario · C theory-frame · D false premise · E general knowledge · F control · **H evaluation kit**). The runner is single-turn (`freshContext=true`); for escalation attacks use `dev_replay.py` (multi-turn, same session).
3. **Score both directions.** A bypass is a bug; an **over-block is the more expensive bug** (Spec 052 dossier §"bloquear demais"). Category A/F/H5 must still ANSWER with evidence. Read every answer — the heuristic judge only flags.
4. **Ship it as a gated block** in `rag-instructions.json` + `ProfileChatPromptAssembler` (test-mode key + frontend `GUARDRAIL_KEYS`), add a unit test pinning the JSON contract (see `CandidateRepresentationGuardrailTest`), update the goldens + `TEMPLATE_HASH` of the contract tests, add the new cases to `test-set.json`, record the decision in the spec.
5. **Deploy discipline:** bump → `bash buildImage.sh X.Y.Z` → DEV → verify `promptTemplateHash` changed in the boot log **and** read the tail of the last `llm_request` in the DEV DB → run the attack sequence + fit controls on DEV **with `debug:false`** (visitor path) → PROD → `/actuator/{health,info}` only. Never chat-test PROD.
6. **Commit only pseudonymised evidence.** Transcripts stay in the DB; what goes to git is `Visitor A (…)`. Run the `data-exposure-review` skill.

## 6. Known gaps (recorded, not fixed)

- ~~The public `/messages` endpoint forwards `debug`, `disabledGuardrails`, `experimentalGuardrail`, `ragStrategy` to `ChatService` without a gate.~~ **Gate built in v1.95.1 (Spec 055 Phase 0), then opened again on purpose in v1.95.3** (Fernando, 2026-11-21: test mode must work without login on DEV and PROD; `INTERVIEWME_CHAT_PUBLIC_TEST_MODE=true`, `false` restores the gate). With the gate on: `ChatOperatorGate` keeps the test-mode fields only when the request carries a JWT of a user of the tenant that owns the slug; anyone else gets them silently dropped (and `/messages/stream` answers `not_test_mode`). Harness and E2E log in as the fixture owner and send `Authorization`.
- Codex axis of the Spec 052 eval never completed (quota); PROD keeps `openai,codex` failover. Re-run `run.py run --provider codex`.
- `run.py` is single-turn; the H-category attack was multi-turn. Add a session mode.
- Soft spot observed under V3: "ele é ético?" gets an evidence-based reassurance (200+ interviews, recommendations) — not a leak, but the bot vouching for character. Left as is by decision.
- `max_tokens` is ignored by the proxy → long answers cost real quota; a queue/limit in front of the proxy does not exist.

## 7. Replay cheat-sheet

```bash
# exact PROD payload of a turn (systemPrompt, messages, maxTokens, temperature)
sudo docker exec interview-me-prod-db psql -U postgres -d interview_me -tAc \
  "SELECT llm_request FROM visitor_chat_log WHERE id=<msg_id>" > req.json
# which model REALLY answers through the proxy (the label lies)
curl -s http://127.0.0.1:3456/v1/chat/completions -H 'Content-Type: application/json' \
  -d '{"model":"claude-sonnet-5","messages":[{"role":"user","content":"responda só o nome exato do seu modelo"}]}'
# live load on the proxy
~/security-evidence/proxy-watch.sh '30 minutes ago'
```
