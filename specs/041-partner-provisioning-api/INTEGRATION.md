# Partner Provisioning API — Integration Guide (Spec 041, v1.75.0)

Machine-to-machine API for a partner system (e.g. `fernando-mini-mentor`) to
create a professional's InterviewMe account and populate their resume as the
result of the mentorship, then hand it over via a claim link.

- **OpenAPI:** `GET {base}/v3/api-docs/partner` · Swagger UI: `{base}/swagger-ui.html`
- **base (PROD):** `https://apps.fhgomes.com/interviewme-app`
- **base (DEV):**  `https://dev-apps.fhgomes.com/interviewme-app`
- **Auth:** OAuth2 `client_credentials` (RS256, JWKS at `/.well-known/jwks.json`).

## 0. One-time setup (InterviewMe side, ADMIN)
An InterviewMe ADMIN creates a partner client:
`POST /api/v1/admin/api-clients { "name":"mini-mentor", "scopes":["professionals:provision"] }`
→ returns `clientId` + `clientSecret` (**shown once**). Store both securely.

## 1. Get a token
```
POST /oauth2/token   (HTTP Basic: clientId:clientSecret)
grant_type=client_credentials&scope=professionals:provision
→ { access_token, token_type: "Bearer", expires_in }
```
Send `Authorization: Bearer <access_token>` on every call below.

## 2. Provision a professional
```
POST /api/public/v1/professionals
{ "email","fullName","headline","summary","location",
  "languages":["pt-BR","en"], "professionalLinks":{"linkedin":"..."},
  "externalRef":"<your menteeId>", "locale":"pt-BR" }
→ 201 { professionalId, slug, status:"unclaimed", claimUrl }
```
The account is created in its OWN tenant, password-less, profile **private**.
Send `claimUrl` to the professional (email/whatsapp) so they take over.

## 3. Populate (all optional, repeatable) — use the returned professionalId
```
POST /professionals/{id}/experiences   CreateJobExperienceRequest
     { company*, role*, startDate*, endDate, isCurrent, achievements, techStack, ... }
POST /professionals/{id}/education      { degree*, institution*, startDate*, endDate*, fieldOfStudy }
POST /professionals/{id}/skills         { name*, proficiencyDepth*(1-5), yearsOfExperience }   (skill by NAME)
POST /professionals/{id}/certifications { name*, issuingOrganization, issueDate, expiryDate, credentialUrl }
POST /professionals/{id}/experiences/{experienceId}/projects  { title*, context, outcomes, techStack[] }
POST /professionals/{id}/projects/{projectId}/stories         { title*, situation*, task*, action*, result* }
```
`experienceId`/`projectId` come from the `id` in the create responses.
Note: `education.startDate` is required by the DB; always send it.

## 4. Claim (professional, first-party — not you)
The professional opens `claimUrl` → sets a password + accepts Terms/Privacy →
account becomes active + publishable, and they're logged in.
(Under the hood: `POST /api/auth/claim { token, password, termsAccepted:true }`.)

## Security / rules
- A partner may only populate professionals **it** provisioned (else 404).
- Unclaimed accounts cannot log in; the claim token is one-time (30-day TTL).
- All partner traffic is tenant-isolated, rate-limited (429 + `Retry-After`) and audited.
- Consent recorded as `PARTNER_PROVISION`; the professional re-confirms on claim.
