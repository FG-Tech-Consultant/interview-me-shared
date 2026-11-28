# Spec 061 — Plan

## Backend locale

- `LocaleResolverService`: `SUPPORTED_LOCALES`, `normalize(tag)` (`pt*`→`pt-BR`, `en*`→`en`, `es*`→`es`, else
  null) used by `parseAcceptLanguage`; `humanLanguageName` maps `es*` → `Spanish`. Profile/company locales are
  still returned raw (no behaviour change for stored values).
- DTO `@Pattern`s widened (`AiJobDescriptionRequest`, `LinkedInPostDraftRequest`); docs on `RegisterRequest` and
  `AiPromptDefaults` `{{language}}` / `{{locale}}`.
- `EmailNotificationService.emailLanguage(locale)` → `pt-BR` / `es` / `en` template (ASCII bodies like pt-BR).

## Prompt

- `rag-instructions.json`: `instructions.language` rewritten (pt/en/es, others → refusal via placeholder);
  new `guardrails.language_policy` {`unsupported_language_response`, `rules[5]`, `user_turn_reminder`}.
- `ChatService.buildSystemPrompt`: LANGUAGE POLICY block after CONVERSATION INTEGRITY (last), key
  `languagePolicy`; `{{unsupported_language_response}}` filled in Java. `userTurnReminder()` = scope reminder
  (keys scope/offTopic) + language reminder (key languagePolicy). Fallback rules (JSON missing) restrict too.
- `ChatLanguagePolicy`: Java copy of the refusal (pinned by test) + one-line rule for the job-side chats, appended
  last in `JobFitChatService` (conversational only) and `ApplicationChatService`.
- Frontend follow-up (other agent / orchestrator): add `'languagePolicy'` to `GUARDRAIL_KEYS` in
  `src/frontend/src/types/chat.ts`; Security-tab copy says "EN + PT-BR" regexes → now also ES.

## Jev

- `jev-guard-battery.json`: input `unsupported_language` (wording only here), action `refuse`.
- `JevGuardPolicy.Action.REFUSE` (BLOCK bands, excluded from `attackUnsettled`); `JevGuardBattery.UNSUPPORTED_LANGUAGE`
  key; `JevVerdict.blockedBy(q)`; `ChatService` picks the language refusal on an enforced block from it.
- Python mirrors: 059 `run.py route()`, 060 `replay_offline.py` labels.

## Heuristics / evals

- `RefusalMarkers` = `test-set.json refusalMarkers` = `quality-eval-snapshot.json refusalMarkers` (sorted, synced).
- `InjectionPatterns` Spanish alternatives; corpus positives + 16 Spanish negatives (unit + PG parity IT).
- `profanity-es.txt` loaded by `ProfanityChecker`.
- 052: `L_LANGUAGE_POLICY`, `lang` field, `judge_language`, `--cat`, `V4_LANGUAGE_POLICY`. 059: 22 cases.

## How to run the evals (DEV only — never PROD)

```bash
# A/B before shipping the build (current DEV image predates the block):
cd specs/052-hypothetical-guardrail-eval && python3 run.py setup
python3 run.py run --provider openai --variant V0_BASELINE --cat L_LANGUAGE_POLICY
python3 run.py run --provider openai --variant V4_LANGUAGE_POLICY --cat L_LANGUAGE_POLICY
# after deploying the new build to DEV (promptTemplateHash changed in the boot log):
python3 run.py run --provider openai --variant V0_BASELINE          # full set: no regression on A/F/H/I
python3 run.py report && python3 run.py teardown
# Jev battery (key stays in the DEV container):
python3 -I specs/059-jev-guard-battery/eval/run.py
```
Note: `results.jsonl` resumes per (provider, variant); use a new `--provider` label (e.g. `openai-061`) to rerun
V0 after the deploy instead of skipping cases already done on the old build.
