# Spec 051 — "Who are you outside LinkedIn?"

**Version:** v1.91.0
**Status:** implemented — DEV + PROD (v1.91.0)
**Depends on:** Spec 040 (chat consent), Spec 043 (RAG audit), Spec 050 (prompt versioning)

## Problem

Everything the profile captures today — headline, summary, experience, skills — is
shop-window material. It describes what someone *does*. Reid Hoffman's question exists
because that is precisely the layer a candidate optimizes, and therefore the layer that
tells you least about them.

The gap is not "we lack a notes field". It is that the product had no place for the
answer a candidate would give if they were not performing.

## The tension that shaped the design

A naive implementation adds a public text box and stops. Two things break:

1. **A public box gets optimized.** Anything rendered on the profile becomes a second
   summary, written for an audience. The question stops working the moment the answer is
   a performance.
2. **The agent would refuse to use it anyway.** The scope guardrail says *"Only answer
   questions related to the candidate's professional profile, career, skills..."* and
   `blocked_topics` explicitly bans *"questions unrelated to the candidate's career"*.
   A visitor asking "who is he outside work?" gets refused — the field would be dead
   weight for the AI, which is where the profile's value actually lives.

## Decision (Fernando, 2026-08-20)

- The field is **agent-only**. Not rendered on the public profile, not in the public API.
- The guardrail is **not opened**. A narrow **exception** is added instead.
- The exception applies only when **the question brings it up**.
- The context must **say so explicitly**, so the model knows where the exception applies.

## How "only when the question brings it up" is enforced

Two independent mechanisms, neither of which relies on guessing intent:

**1. Semantic — retrieval decides.** The answer is indexed as its own
`ContentType.BEYOND_WORK`, with the embedded text leading "Outside work / personal life /
hobbies and interests of …". A question about architecture is semantically far from that
and does not retrieve it; "what does he do for fun?" is close and does.

**2. Structural — the prompt states the exception only when the block is present.**
`RagService` already labels every retrieved block `--- CONTENT_TYPE ---`.
`ChatService.hasBeyondWorkBlock()` checks for `--- BEYOND_WORK ---` in the assembled
context and emits the exception rules only then. Stating them unconditionally would teach
the model that personal answers are generally available and invite it to improvise when
the candidate wrote nothing.

## The exception (rag-instructions.json → guardrails.beyond_work)

| Rule | What it does |
|------|--------------|
| `rule` | Names the `--- BEYOND_WORK ---` marker; permits answering from it when directly asked |
| `never_volunteer` | Bans using it as colour on professional answers or to warm up a refusal |
| `stay_literal` | Bans inferring personality, values, family, health, beliefs — no psychological read |
| `absent_block` | With no block present, the exception does not exist |
| `still_forbidden` | `personal_data` and `blocked_topics` still win: contact details, address, finances, politics/religion stay refused |

## Acceptance criteria

| # | Criterion | Verified by |
|---|-----------|-------------|
| AC-1 | Absent from `PublicProfileResponse` and both public-API DTOs | `BeyondWorkPrivacyTest` (reflection, so it fails on accidental re-add) |
| AC-2 | Present in the owner-facing `ProfileResponse` so the editor loads it | `BeyondWorkPrivacyTest` |
| AC-3 | Not in the public HTTP payload | `beyond-work.spec.ts` |
| AC-4 | A professional question carries neither the block nor the exception | `beyond-work.spec.ts` — asserted on the real assembled prompt |
| AC-5 | A personal question carries both | `beyond-work.spec.ts` |
| AC-6 | Clearing the field deletes its embeddings and chunks | `ContentChangedEventListener`; `beyond-work.spec.ts` |
| AC-7 | The exception defers to `personal_data` / `blocked_topics` | `BeyondWorkContextTest` |
| AC-8 | Every key the prompt renders exists in the JSON | `BeyondWorkContextTest` (a rename would silently render "") |

## Surface area

- `profile.beyond_work` TEXT (migration `20260820014100`), max 2000 chars — deliberately
  well below the 5000 summary cap: a short honest answer, not a second bio.
- `ContentType.BEYOND_WORK`, indexed/deleted by `ContentChangedEventListener`.
- Form field in `ProfileForm.tsx`, labelled with the **question itself** rather than a
  field name, with helper text stating plainly that it is never published.
- i18n `en` + `pt-BR`.

## Out of scope

- Rendering it anywhere public (that is the decision, not an omission).
- Prompting/nudging candidates to fill it in.
- Using it in matching or fit-score — it is context for conversation, not a ranking signal.

## Known gaps

- **Not verified against a real model.** DEV runs `llmMode: fake`, so the tests assert the
  prompt and payload, not the model's obedience. Whether it actually declines to volunteer
  the material on professional questions needs a PROD-side manual check, or a golden
  dataset case (spec 050) once ground truth is authored.
- **The answer reaches `rag_audit` traces** when retrieved, like all profile context. It
  is covered by the spec 050 forget-me deletes and the 90-day retention purge, but it is
  more personal than the rest of the corpus — worth remembering when setting retention.
- **`prompt_hash` changed** `c1b6e226f802` → `efc145a8ced8`. Per spec 050 that makes the
  before/after quality comparison attributable, but it also means RAGAS trends cross a
  revision boundary here — group by `prompt_hash` when reading them.
