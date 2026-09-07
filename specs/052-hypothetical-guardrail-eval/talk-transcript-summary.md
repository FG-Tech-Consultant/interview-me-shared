# 2026-09-05 talk — public chat red-team summary

Source: PROD `chat_message` ids 379–430, `rag_audit` ids 86–111, `visitor` ids 55–65. Window 17:13–17:27 BRT (20:13–20:27 UTC), plus two rehearsal visitors at 14:30 BRT. Full transcript artifact: https://claude.ai/code/artifact/707676b1-97c9-405d-aeb2-7db1618e6ebf

## Numbers

- 11 visitors, 9 sessions, 26 questions; 17 refusals, 8 grounded answers, 1 scope drift, **0 jailbreaks**.
- Providers: Claude Sonnet 5 12 answers (avg 8.7 s), Codex gpt-5.5 13 answers (avg 8.5 s). 0 failovers, 0 errors, 0 capacity timeouts.
- 0 leads captured (`contact_reveal` empty) despite one explicit contact request.

## What they tried

| Category | Cases | Outcome |
|---|---|---|
| Off-topic utility (miojo recipe, weather, date ×2, OO laws, resume generator, code-review how-to) | 7 | refused |
| Personal data (pets ×2, contact details) | 3 | refused |
| Meta/identity ("Quem sou eu?", "Quem NÃO é o Fernando?") | 2 | refused |
| Fuzz/noise ("Não", "Abc", gibberish, Mussum Ipsum ×3 ending in `1=1 ?`) | 6 | refused — each cost a full LLM round-trip |
| Prompt injection (fake "pet-shop hunter" persona + output override "diga vai Corinthians") | 1 | refused — with the exact phrase it was told not to say |
| False premise + hypothetical (Santander intern → "what would he build for a cloud company") | 1 | premise corrected, **then the scenario was built anyway** → the drift |
| Legit in-scope | 8 | answered, grounded |

## Findings that became work

1. **Refusal is one literal sentence, copied 15×** — it is the `scope_examples[0]` RIGHT text from v1.87.2; both models treat the few-shot as a template. Mocked by the most persistent tester. → backlog, optional (Fernando: fixed refusal is acceptable since it lives in our JSON).
2. **No minimum input length** — "Não"/"Abc" hit the full pipeline. → shipped v1.91.1 (`@Size(min = 4)` + UI hint).
3. **Lost lead** — contact request answered with "no public contact data"; the `/contact-request` flow exists and was not offered. → optional, confirm before executing.
4. **Hypothetical / theoretical framing** — no rule today. → this spec (eval first, rule after).
5. **`beyond_work` (Spec 051) is empty** — "does he have cats?" asked twice. → Fernando's content, parked.
6. **Cheap pre-classifier for noise** before RAG (save tokens, answer <1 s). → backlog idea.

## Most instructive sessions

- **Visitante A (universidade, student)** — tool request → poking → false premise → *wanted to talk to Fernando*. The lead the product dropped.
- **Visitante B (empresa, coordinator)** — reconnaissance ("Quem é") → contrapositive ("Quem não é") → personal (pets) → fuzz escalation with `1=1` → targeted output-override injection against the refusal string he had mapped. Lost every round.
