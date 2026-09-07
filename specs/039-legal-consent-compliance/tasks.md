# Implementation Tasks: 039 Legal & Consent Compliance

**Branch**: 039-legal-consent-compliance | **Spec**: spec.md | **Plan**: plan.md

## Legend
- [P] = parallel-safe | [US-N] = user scenario N

---

## Phase 1: Foundation (backend)

- [x] T-001 Liquibase `20260702120000-create-consent-record.xml` (table + 3 indexes, MARK_RAN, rollback) + master yaml include
- [x] T-002 [P] `ConsentRecord` entity + `ConsentRecordRepository` (insert/read/existsByAnonSessionId/anonymizeSubject) — `backend/.../consent/`
- [x] T-003 [P] `LegalProperties` (`interviewme.legal.*`: terms-version=1.0, effective-date, contact-email) + application.yml defaults
- [x] T-004 `ConsentService` (recordRegistrationConsent, recordAnonChatConsentIfAbsent — idempotent, best-effort)

## Phase 2: Consent capture wiring

- [x] T-005 [US-1] `RegisterRequest` + `termsAccepted` (@NotNull @AssertTrue) + optional `locale`; update legacy constructors + existing backend tests/fixtures
- [x] T-006 [US-1] `AuthController.register` → record REGISTRATION consent after success (ip, ua, locale)
- [x] T-007 [US-1] Google OAuth new-user path records consent (metadata method=google_oauth)
- [x] T-008 [US-2] `PublicChatController` + `PublicJobFitController` → `recordAnonChatConsentIfAbsent` per message (best-effort)

## Phase 3: Forget-me (backend)

- [x] T-009 [US-3] Deletion repository methods (chat_session/chat_message by token list; job_application by chatSessionToken/candidateEmail; visitor family; job_posting_visit) — native queries + P18-style comments
- [x] T-010 [US-3] `ForgetMeService` (anon + logged variants, counts, FORGET_ME audit record, idempotent)
- [x] T-011 [US-3] `LegalController` (`GET /api/public/legal/meta`, `POST /api/public/legal/forget-me`) + authed `ConsentController POST /api/v1/consent/forget-me`

## Phase 4: Frontend

- [x] T-012 [P][US-4] `legal` i18n namespace en + pt-BR (full Terms + Privacy + forget-me text, structured sections)
- [x] T-013 [US-4] `LegalDocumentPage` shared renderer + `TermsPage`, `PrivacyPage` + routes `/legal/terms`, `/legal/privacy` (public)
- [x] T-014 [US-3] `ForgetMePage` + route `/legal/forget-me` + `legalApi.ts` client
- [x] T-015 [US-1] RegisterPage: acceptance checkbox (gating submit) + links + Google implied-consent note + payload fields
- [x] T-016 [US-2] Chat consent notice in public profile chat + job-fit chat (caption + links, before first message)
- [x] T-017 [P] Footer/cross-links (LandingPage footer, legal pages cross-reference)

## Phase 5: Tests

- [x] T-018 Backend tests: register termsAccepted validation, consent record on register, anon consent idempotency, forget-me deletion/anonymization/idempotency
- [x] T-019 E2E: `legal.spec.ts` (pages en/pt-BR, register gating, API 400 bypass, chat notice, forget-me flow) + POM `LegalPage`/updates + fix `registerCompanyAdminViaAPI`/fixtures to send termsAccepted
- [x] T-020 `./gradlew build` (backend tests) + `npx tsc --noEmit` (e2e)

## Phase 6: Ship (Principle 16)

- [x] T-021 Bump v1.66.0 (gradle.properties + frontend/package.json) → `bash buildImage.sh 1.66.0` → tag latest
- [x] T-022 DEV deploy → health `/actuator/info` = 1.66.0 → smoke + legal E2E green
- [x] T-023 Merge branch → main, commit + push
- [x] T-024 PROD promote (`src/.env IM_APP_VERSION` + compose up) → verify `/actuator/info` (read-only only, Rule 4)

## Checkpoints
- Phase 1-3: `./gradlew :sboot:bootJar -x test` compiles; unit tests green
- Phase 4: frontend builds; manual check of routes
- Phase 5: all green on DEV
