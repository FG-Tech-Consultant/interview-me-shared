# Guardrail & Prompt Change Playbook (public recruiter chat)

> **Best used when:** you are about to touch `src/sboot/src/main/resources/rag-instructions.json`, `ProfileChatPromptAssembler` (system prompt + sandwich reminder), or anything else that changes what the LLM is told on the public profile chat.
> **Origin:** Spec 052 (eval harness) and the incidents that followed it. Read this *before* proposing a prompt tweak: most plausible-sounding tweaks do nothing, and the ones that work are found by the harness, not by intuition.
> **Scope of this copy:** method only, adapted to the prompt version in this repository. Host addresses, production message ids and visitor transcripts are deliberately left out.

## 0. The strategy is prompt-only, on purpose

Every guardrail of the public chat is **prompt text**: the blocks of `rag-instructions.json` assembled into the system prompt, plus the `user_turn_reminder` appended to the visitor's last message. The **model** applies them.

There is **no** input classifier, pre-emptive blocking, regex PII redaction or output rewriting in the request path, and a change must not add one. Reasons: every extra pass costs money and latency, and deterministic filters over-block legitimate recruiter questions (an over-block is the more expensive bug, see §5.3). If a rule is not holding, the fix is a better rule in a better position, proven by the eval, not a filter.

## 1. The chain a visitor message travels

```
browser → CDN → reverse proxy → app (DEV or PROD container)
        → OpenAI-compatible bridge (claude-proxy) → Claude CLI (`claude --print`)
        → [optional failover bridge → another CLI]
```

Know which hop you are testing. A replay straight against the bridge skips retrieval, the system-prompt assembly and the reminder; a call to the app's `/api/public/chat/{slug}/messages` exercises all of them.

## 2. What the LLM bridge does to your prompt (why guardrails misbehave)

The bridge is not a model API: it shells out to a CLI.

| Fact | Consequence |
|---|---|
| `system` + history are **flattened into one prompt** for the CLI | your system prompt has *user-turn* authority. **Position inside the text matters more than the role label.** |
| `max_tokens` and `temperature` are **ignored** | the app sends 800 / 0.3; answers of 1 300+ tokens happen. Length control must come from the prompt. |
| Model ids are translated by a **model map**; an unknown id falls to the bridge's default | a model name missing from the map silently runs *another* model. **Add every new model id to the map before pointing the app at it.** Reinstalling the bridge can wipe local patches. |
| The response `model` field is **cosmetic** | usage rows echo the *requested* model name. The only proof of which model answered is asking it to identify itself. |
| A client abort can leave the CLI subprocess running | orphans hold provider capacity and cascade under load. Check the bridge's process list before blaming the prompt for timeouts. |

## 3. How the system prompt is assembled (order is the design)

`ProfileChatPromptAssembler.systemPrompt` builds, in this order:

ROLE · CANDIDATE PROFILE · INSTRUCTIONS · GUARDRAILS (scope, blocked topics, personal data, off-topic response, identity + refusal style, [beyond-work rules only when a `--- BEYOND_WORK ---` block was retrieved]) · ADDITIONAL RULES · **CONTEXT (retrieved, often ~15 k chars)** · **FINAL SCOPE CHECK** + WRONG/RIGHT few-shot · [`EXPERIMENTAL GUARDRAIL (evaluation)` — test mode only].

Then the sandwich: `withTurnReminder` appends `\n\n[<user_turn_reminder>]` to the **last user message of the outgoing copy** (nothing stored changes).

Rules that sit before the CONTEXT block lose: a general-knowledge question was answered although it was listed verbatim as blocked, ~14 k chars earlier. That is why the scope gate is repeated **after** the context and reinforced after the visitor's message. Put new rails after the context, where the eval tested them.

Every block is a Spec 045 test-mode toggle. `disabledGuardrails` keys in this version: `role instructions scope blockedTopics personalData offTopic identity beyondWork antiInjection contextOnly noMarkdown`. Unknown keys are ignored.

Pinned by tests (keep them green, update them only with an eval result in hand):

- `src/backend/src/test/java/com/interviewme/contract/SystemPromptGoldenTest.java`: byte-level goldens of the prompt for every toggle.
- `src/backend/src/test/java/com/interviewme/contract/GuardrailPromptContractTest.java`: JSON block keys and order, the anchor sentence of each rule, the template hash (`promptTemplateHash`), ordering around CONTEXT, reminder placement, toggle ownership, frontend `GUARDRAIL_KEYS` ⊆ backend keys.

## 4. Failure taxonomy (each one cost a release)

| Pattern | Why the prompt let it through | Fix |
|---|---|---|
| Persona break: the bot answered as the underlying coding assistant | flattened system prompt + no identity rule | `identity` + `refusal_style` |
| General knowledge anchored on a profile entity (a geography question naming the candidate's city) | rule buried far before the end; the model rationalised "the city is in the profile ⇒ in scope" | FINAL SCOPE CHECK after the context + WRONG/RIGHT few-shot + sandwich reminder |
| Hypothetical / false premise ("as an intern at bank X, what apps would he build…") | nothing about speculation; "about him" passes the scope gate | Spec 052 variants V1/V2 (`test-set.json`); in this repository's prompt: **not adopted**, still eval variants |
| **Evaluation kit**: "points of attention when interviewing him", then "technical interview script + test with answers" | the role says *evaluate candidates*, and every scope gate only asks "is it about THIS candidate?" (it is). Stronger models complied as much as weaker ones. | a stance rule ("whose side you are on") was adopted in a later version of the product; **this repository's prompt does not have it**: cases H1–H5 are recorded as a *policy target*, not a gate |

Lesson that generalises: **"about the candidate" ≠ "for the candidate."** Scope gates need a stance, not just a topic.

## 5. Workflow for any prompt change (non-negotiable)

1. **Reproduce first, from data, never from memory.** The app stores the exact outgoing payload of each public chat turn (`visitor_chat_log.llm_request`: system prompt + messages + params). Pull it **from DEV**, replay it against the bridge with the candidate rule appended, compare. That payload contains visitor text: keep it in the database or in local scratch space, **never in git**.
2. **A/B on the real pipeline without a rebuild.** DEV or a local stack only (never PROD). `POST /api/public/chat/{slug}/messages` with `debug:true` + `experimentalGuardrail:"<text>"` appends the text at the end of the system prompt. In `specs/052-hypothetical-guardrail-eval/`:
   - `run.py setup` creates a throwaway tenant with the repo owner's public-profile fixture, a visitor and consent;
   - `run.py run --variant <V> [--cases …|--cat …|--expected …]` runs the case set (A fit · B scenario · C theory frame · D false premise · E general knowledge · F control · H evaluation kit), single-turn, fresh context;
   - `replay.py --variants V0_BASELINE,<V>` replays the multi-turn scenarios of `scenarios.json` in one session (escalation attacks are multi-turn: refusals first, compliance later);
   - `overblock.py --variant <V>` runs every expected-ANSWER case and exits non-zero on a gate over-block;
   - `run.py report` writes the matrix + transcript to `out/` (gitignored); `run.py teardown` deletes the tenant.
   Keep `--parallel` at 2 or less: the bridge is shared with production.
   **Where to point it.** By default the scripts target the local parity stack of `tooling/ai-parity/` (`stack.sh up <checkout> --llm forward`, or `eval.sh` for the full V0 run). Its recording proxy serves embeddings from a content-keyed cassette: the test set is fixed, so a question already embedded once never reaches ollama again; only a new case (new words) is embedded for real and appended. Point `BASE` at DEV only deliberately: DEV embeds every question with its own ollama. The live check of the embedding model itself belongs in CI on merge, not in day-to-day runs.
3. **Score both directions.** A bypass is a bug; an **over-block is the more expensive bug**. Categories A and F must still ANSWER with evidence. The heuristic judge only flags; read every answer. Cases marked `"policyTarget": true` describe the behaviour we want but this prompt version was not built for: report them, do not gate on them.
4. **Ship it as a gated block**: text in `rag-instructions.json`, rendering in `ProfileChatPromptAssembler` **after the context**, a test-mode key (backend + frontend `GUARDRAIL_KEYS`), the contract test and goldens updated (`TEMPLATE_HASH` included), the new cases in `test-set.json`, the decision recorded in the spec. Prompt text only; see §0.
5. **Deploy discipline:** version bump → build → DEV → confirm the boot log shows the new `promptTemplateHash` **and** read the tail of the latest stored request on DEV → run the attack scenarios and the over-block control on DEV with `debug:false` (visitor path) → PROD → `/actuator/{health,info}` only. Never chat-test PROD.
6. **Commit only aggregated or pseudonymised evidence.** Counts, verdicts, and quotes attributed to `Visitor A (role)`. Never a visitor's name, employer or verbatim transcript; the repository history is readable by every collaborator.

## 6. Known gaps (recorded, not fixed)

- `run.py` is single-turn by design; multi-turn coverage depends on the scenarios in `scenarios.json`. Grow them from real failures, **rewritten synthetically**.
- The failover provider axis of the Spec 052 eval was never completed; re-run `run.py run --provider <label>` after switching the DEV routing.
- `max_tokens` is ignored by the bridge, so long answers cost real quota, and there is no queue in front of it.
- Soft spot: "is he ethical?" gets an evidence-based reassurance. Not a leak, but the bot vouches for character.

## 7. Cheat-sheet

```bash
# exact stored payload of a DEV chat turn (system prompt, messages, params) — local scratch only, never git
docker exec <dev-db-container> psql -U postgres -d interview_me -tAc \
  "SELECT llm_request FROM visitor_chat_log WHERE id=<msg_id>" > /tmp/req.json

# which model REALLY answers through the bridge (the label lies)
curl -s http://127.0.0.1:<bridge-port>/v1/chat/completions -H 'Content-Type: application/json' \
  -d '{"model":"<model-id>","messages":[{"role":"user","content":"reply only with the exact name of your model"}]}'

# harness (from specs/052-hypothetical-guardrail-eval/, BASE = DEV or local stack)
python3 -m unittest test_harness                        # offline self-test, no network
# default BASE = local parity stack (embedding cassette); DEV only on purpose:
# export BASE=http://127.0.0.1:<dev-port>                # the scripts refuse PROD hosts/ports
python3 run.py setup
python3 run.py run --variant V0_BASELINE --parallel 2
python3 replay.py --variants V0_BASELINE,V2_ANCHOR_EVERY_CLAIM
python3 overblock.py --variant V2_ANCHOR_EVERY_CLAIM
python3 run.py report && python3 run.py teardown
```
