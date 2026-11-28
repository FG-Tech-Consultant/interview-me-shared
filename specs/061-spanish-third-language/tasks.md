# Spec 061 — Tasks

- [x] T-061-01 Locale contract: `LocaleResolverService` (es, `SUPPORTED_LOCALES`, `normalize`), DTO patterns,
      `RegisterRequest` doc, Spanish emails + tests (`LocaleResolverServiceTest`, `EmailNotificationServiceLocaleTest`)
- [x] T-061-02 DB: confirm no check constraint on locale columns (none — no migration needed)
- [x] T-061-03 Chat policy: `rag-instructions.json` (`instructions.language`, `guardrails.language_policy`),
      `ChatService` block + reminder + fallback, `ChatLanguagePolicy`, job-fit + application chat,
      `AiPromptDefaults` + `LanguagePolicyGuardrailTest`
- [x] T-061-04 Jev: `unsupported_language` question, `REFUSE` action, refusal selection in `ChatService`,
      `JevGuardPolicyTest` / `JevGuardClientTest` / `ChatServiceJevGuardTest`, Python mirrors
- [x] T-061-05 Heuristics: refusal markers (Java + test-set + snapshot), `InjectionPatterns` es + corpus,
      `profanity-es.txt` + `ProfanityCheckerTest`
- [x] T-061-06 Evals: 052 `L_LANGUAGE_POLICY` + `V4_LANGUAGE_POLICY` + `--cat`; 059 `es_*` / `lang_*` / `mix_*`
- [x] T-061-07 Verify: `./gradlew :sboot:bootJar -x test`, `:ai-chat:test`, `:backend:test`
- [ ] T-061-08 (orchestrator) frontend: `'languagePolicy'` in `GUARDRAIL_KEYS`; Security-tab copy "EN + PT-BR + ES"
- [ ] T-061-09 (orchestrator) bump version, build, DEV deploy, check `promptTemplateHash` changed, run the 052
      `L_LANGUAGE_POLICY` + full V0 set and the 059 eval on DEV, read every answer, then PROD

## Follow-ups 1.100.1

- [x] T-061-10 Legal: en + pt-BR Terms §18 / Privacy §18 state the pt-BR/en/es clause (EN and ES courtesy,
      Portuguese prevails); document version 1.3 → 1.4, effective 2026-11-28 (`LegalProperties` +
      `application.yml`); `policy_document` stays v1 (no re-consent); roadmap_terms.md §4 entry
- [x] T-061-11 DB: `20261128004013-profile-locale-nullable-unknown.xml` — drop NOT NULL + default, `en` → NULL
      (preconditions on `information_schema`, rollbacks); `Profile.locale` default `null`
- [x] T-061-12 Writes: `ProfileService.createProfile(userId, req, localeHint)` from POST Accept-Language and the
      provisioning hint; claim stores the claimer's locale; `PUT /api/profiles/me/locale` +
      `ProfileService.updateOwnLocale`; welcome e-mail uses the register hint (`UserRegisteredEvent.locale`)
- [x] T-061-13 Owner vs visitor: visitor-chat notification e-mail uses the owner's `profile.locale`
- [x] T-061-14 Frontend: `api/ownerLocale.ts` (`syncOwnerLocale`, plain axios so a stale token cannot redirect a
      visitor to /login), wired in `LanguageSelector` and `SettingsPage`
- [x] T-061-15 Tests: `LocaleResolverServiceTest` (+5), `ProfileServiceLocaleTest` (8), `AuthServiceLocaleTest` (3),
      `EmailNotificationServiceLocaleTest` (+2), `ProfileControllerTest` (+4); `:backend:test` 953 tests green;
      migration SQL checked by hand on a throwaway postgres:18.3 (Liquibase is off in the test profiles)
- [ ] T-061-16 (orchestrator) bump 1.100.1, build, DEV deploy; check the Liquibase log for `20261128004013-{1,2,3}`
      and `SELECT locale, count(*) FROM profile GROUP BY 1` on DEV; legal pages show "Version 1.4"; then PROD
