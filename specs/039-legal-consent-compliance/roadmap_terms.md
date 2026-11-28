# Legal & Terms Roadmap — pending items tracker

Source: `legal-audit-v1.2.md` (2026-07-03 metaprompt audit, score 7/10) + Fernando's decisions.
Live docs: terms/policy **v1.4** (effective 2026-11-28). Bump to v2.0 on the attorney pass.

## Status legend
🔴 needs Fernando decision · ⚖️ needs attorney · 🟡 engineering, scheduled · ✅ done

---

## 1. Fernando decisions

| Item | Status | Notes |
|---|---|---|
| Entity structuring | ✅ 2026-07-03 | FHSG Software & Entertainment (CNPJ 24.630.201/0001-30, Maringá/PR) published as controller on legal pages + landing footer (v1.68.3). |
| Encarregado (DPO) designation | 🟡 partial | DPO line published pointing to the contact e-mail (v1.68.3). Optionally add a named person later; check ANPD Res. 2/2022 small-agent relief with counsel. |
| Dedicated privacy@ address (replace personal Gmail) | 🔴 | Cheap, high-credibility fix; also feeds `interviewme.legal.contact-email`. |
| Lead opt-in default TRUE — what does it govern? | 🔴 | If it gates consent-based data sharing, pre-checked default is invalid consent under LGPD. Confirm scope (audit E7). |

## 2. Attorney review pack (batch into terms v2.0)

| Item | Status | Notes |
|---|---|---|
| Anon-visitor legitimate-interest re-mapping validation | ⚖️ | Implemented in v1.3 (Privacy §5, Terms §1/§12); attorney validates the LIA (balancing test). |
| Marco Civil art. 15 mapping | ⚖️ | Engineering mitigation shipped (audit-log retention 90→180d, v1.68.2). Attorney decides whether visit events / chat session metadata are statutory "registros de acesso a aplicações" (would carve them out of forget-me with a 6-month floor). |
| Art. 33 international-transfer mechanism | ⚖️ | Confirm the DPAs bundled with OpenAI/Anthropic/Google **API** standard terms carry SCCs acceptable under ANPD Res. 19/2024, then name the mechanism in Privacy §15. Confirmation task, not redesign. |
| CDC validation: liability cap (§15), indemnification (§16), credits/art. 49 (§8) | ⚖️ | Cap = R$0 for free users; art. 51 I risk. v1.3 already added the art. 49 7-day withdrawal line. |
| Sensitive-data clause framing (art. 11) | ⚖️ | Drafted in v1.3 (Privacy §3); validate the volunteered-data / art. 11 §4 rationale. |
| Consent-record IP retention bound | ⚖️ | Consider anonymizing IP in consent records after ~5 years instead of only on forget-me. |

## 3. Engineering backlog (scheduled, not blocking)

| Item | Status | Notes |
|---|---|---|
| Audit-log retention 90→180d + policy text | ✅ v1.68.2 | Conservative Marco Civil floor. |
| **claude-proxy → proper API key for chat** | 🟡 LOW RISK NOW (Fernando 2026-07-03) | Consumer Max plan proxying production traffic: provider-terms + continuity risk, and weakens the "API tiers don't train" statement for that path. Migrate when revenue justifies API cost. |
| Named subprocessor list (hosting VPS, Google SMTP, Cloudflare, LLM providers + country/role) | 🟡 | Makes the Privacy §6 "we update this section" promise operational. Consider a small `/legal/subprocessors` section. |
| Provider-list release guard | 🟡 | Checklist rule: any `LlmRouterService` provider change ⇒ update Privacy §6 same release. |
| "How our AI works" transparency page (non-legal, Grammarly-style) | 🟡 | Cheap; strengthens LGPD art. 20 position for a hiring platform. |
| Re-acceptance flow on material terms change | 🟡 | Schema ready (`consent_record.terms_version`); build UI gate before terms v2.0 ships. |
| Transactional ESP to replace Gmail SMTP | 🟡 | Deliverability + provider-terms + subprocessor accuracy. |
| DPA template for company tenants | 🟡 | Before enterprise sales; applications module = processor role with no instrument today. |
| E2E guard: private-marked content never leaks into public chat answers | 🟡 | Terms §9 makes this a hard warranty ("ignored by the public assistants") — keep it continuously verified. |
| Embeddings lifecycle verification | 🟡 | Confirm content_embedding rows are regenerated on edit and purged on account deletion (audit E2) — the v1.3 text now promises it. |
| Backup rotation period — publish the number | 🟡 | Privacy §11 says "rolling schedule"; put a real N once defined. |

## 4. Shipped history

- v1.0 (v1.66.0, 2026-07-02) — initial Terms/Privacy, consent audit, forget-me
- v1.1 (v1.67.0, 2026-07-02) — provider links, art. 20, output ownership, pt-BR prevalence
- v1.2 (v1.68.0, 2026-07-02) — full expansion 19+18 sections, security hardening
- v1.3 (v1.68.1, 2026-07-03) — audit remediation: embeddings, honest training claim, legitimate interest, sensitive data, non-discrimination, deletion honesty, CDC art. 49
- v1.68.2 (2026-07-03) — Marco Civil retention floor (180d)
- v1.4 (v1.100.1, 2026-11-28) — language-versions clause in Terms §18 / Privacy §18: published in pt-BR, en and es; en + es courtesy translations, Portuguese prevails (es text shipped in v1.100.0 already said so). Non-material: `policy_document` ledger stays v1, no re-consent
