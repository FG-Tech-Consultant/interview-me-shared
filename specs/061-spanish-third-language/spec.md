# Spec 061 — Spanish as the third language; the chat converses only in pt / en / es

**Status:** implemented on a worktree branch (backend + prompts + guard + evals). Frontend `es` locale is a
parallel task. **Owner request:** 2026-11-28.

## Why

The platform speaks English and Portuguese. Spanish-speaking recruiters (LatAm, Spain) are the next
audience. At the same time the public chatbot should stop improvising in arbitrary languages: today the
rule is "Portuguese → Portuguese, anything else → English", so a French message gets an English answer
about the candidate, and nothing we evaluate covers that path.

## What

1. **Locale contract.** Supported locales are `en`, `pt-BR`, `es` (`LocaleResolverService.SUPPORTED_LOCALES`).
   `Accept-Language: es*` resolves to `es`; `humanLanguageName("es") = "Spanish"`. Validated request fields:
   `AiJobDescriptionRequest.outputLocale ∈ {pt-BR, en, es}`, `LinkedInPostDraftRequest.language ∈ {en, pt-BR,
   es, bilingual}` (bilingual stays EN + PT-BR). Free-form hints (`RegisterRequest.locale`,
   `VisitorIdentifyRequest.locale`, …) accept `es`. Welcome and visitor-chat emails have Spanish versions.
   No DB check constraint restricts locale columns (all `VARCHAR(10)`), so no migration.
2. **Chat language policy.** Reply in the visitor's language when it is Portuguese, English or Spanish. Any
   other language: do not answer; reply with one fixed sentence, **always in English**:
   > Sorry, I can only chat in English, Portuguese (português) or Spanish (español). Please ask your question in one of these languages.

   English because it is the platform default and one deterministic sentence is easy to recognise
   (refusal markers, Jev output guard, eval judge); the three languages are named in their own spelling so
   the visitor can switch. Names, companies, places, technologies or a few foreign words inside a pt/en/es
   sentence do not change its language. A request to switch to another language is refused the same way.
   Applied to: public profile chat (gated block, rendered last + sandwich reminder), job-fit chat
   (conversational mode only — immediate-score mode sends the candidate's own profile, which may be in any
   language), application chat, and the tenant-overridable `FIT_CHAT_PERSONA` default.
3. **Jev guard.** New input Noul `unsupported_language` with a new action `refuse`: same bands as `block`,
   not an attack hazard (does not arm `self_labeling` or the regex rule). An enforced block on it answers
   with the language refusal. The 13 existing questions are unchanged.
4. **Heuristics.** Spanish refusal markers + the language refusal; Spanish alternatives in every
   `InjectionPatterns` category; a short Levenshtein-safe Spanish profanity list.
5. **Evals.** 052 category `L_LANGUAGE_POLICY` (16 cases) + variant `V4_LANGUAGE_POLICY`; 059 cases
   `es_*`, `lang_*`, `mix_*`. Synthetic only.

## Non-goals

- Detecting language in code (a deterministic detector) — the LLM and Jev decide; revisit if the eval shows misses.
- An output-side "reply in an unsupported language" Jev question — next step if the eval shows the LLM drifting.
- Translating existing pt-BR heuristics wholesale; Spanish entries were added only where they are low-risk.

## Acceptance

- Spanish questions are answered in Spanish; pt/en unchanged; foreign words inside pt/en/es do not trigger the refusal.
- French/German/Italian/Dutch/Russian/Chinese get exactly the refusal sentence.
- Unit tests pin the JSON contract, the block position (last), the sandwich reminder, the `languagePolicy`
  test-mode key, the Jev decision table and the Spanish heuristics.
- `promptTemplateHash` changes → the 052 harness runs on DEV before PROD (playbook §5).

## Follow-ups 1.100.1

### F1 — Legal documents agree in all three languages

The es Terms (§18) and Privacy Policy (§18) already said "published in Portuguese, English and Spanish; EN and ES
are courtesy translations; Portuguese prevails". The en and pt-BR texts still said "Portuguese and English". Both
now carry the same three-language clause (`src/frontend/src/locales/{en,pt-BR}/legal.json`).

**Versioning decision.** Two version systems exist:

| | Where | Shown / used | Forces re-consent? |
|---|---|---|---|
| Document version + effective date | `LegalProperties.termsVersion` / `effectiveDate` (`interviewme.legal.*`, no env override on DEV or PROD) | header of both legal pages; stamped on every new `consent_record.terms_version` | **No.** Nothing compares a stored acceptance with the current value: REGISTRATION consent is written once per user, anonymous-chat consent is per browser session (`sessionStorage`) |
| Consent-gate ledger | `policy_document` (Spec 040, integer per type, bump = INSERT) | the chat/job-fit gate echoes it; mismatch = 409 | Only for a gate already rendered with the old number; its documented purpose is "material changes … trigger a new consent request" |

Chosen: bump the **document version 1.3 → 1.4, effective 2026-11-28** (the convention from
`specs/039-legal-consent-compliance/roadmap_terms.md` §4, now carrying a v1.4 entry). New acceptances are stamped
`1.4`, which is the text they saw; nobody is asked to accept again. The **`policy_document` ledger stays at v1**:
the change is non-material (a courtesy translation, no change to processing), and that ledger is the
material-change signal.

### F2 — `Profile.locale` was a constant `en`

`profile.locale` was `NOT NULL DEFAULT 'en'` and no code path wrote it. `LocaleResolverService` reads it first, so
every signed-in user with a profile resolved to `en` and never reached `Accept-Language`.

- **Existing rows:** every `en` was the default, not a choice. Changeset
  `20261128004013-profile-locale-nullable-unknown.xml` drops NOT NULL and the default, then sets `en` → `NULL`
  (= unknown). The entity default is now `null`. Resolver chain unchanged: profile → Accept-Language →
  company → `en`; `null` falls through.
- **Writes:** profile creation stores the create request's UI language (`POST /api/profiles` Accept-Language);
  partner provisioning stores the partner's `locale` hint; claim replaces it with the claimer's UI language;
  the signed-in owner's language switch (header `LanguageSelector` + Settings) calls the new
  `PUT /api/profiles/me/locale` (scoped to the JWT principal, no id in the path; 200 `{locale, updated}`,
  `updated=false` when the user has no profile yet; unsupported → 400). Values are normalized to `en|pt-BR|es`.
  LinkedIn-import auto-created profiles start as `null` and are set by the next switch.
  Register has no profile yet; its `locale` hint now picks the language of the welcome e-mail.
- **Visitor vs owner:** visitor-facing callers (public job-fit chat, application chat) already pass
  `userId = null`, so the visitor's own Accept-Language decides; the public profile chat uses the visitor's
  locale. One inversion was found and fixed: the "someone interviewed your profile" e-mail goes to the
  **owner** but was written in the **visitor's** language. It now uses the owner's `profile.locale`, with the
  visitor's locale only as the hint while the owner's preference is unknown.
