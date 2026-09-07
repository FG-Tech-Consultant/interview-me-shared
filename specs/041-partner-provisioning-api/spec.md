# Spec 041 — Partner Provisioning API (M2M)

## Problem
External partner systems (e.g. `fernando-mini-mentor`) need to programmatically
create a professional's InterviewMe account and populate their resume as the
"result of the mentorship", then hand the account over to the professional.

## Decisions (locked with Fernando 2026-07-06)
1. **Granular endpoints**: `POST /professionals` creates the account, then
   `POST /professionals/{id}/{experiences|education|skills|projects|stories|certifications}`.
2. **Partner-token model**: one partner OAuth2 client (scope `professionals:provision`,
   ADMIN-granted) creates AND populates every professional; each create returns a `claimUrl`.
3. **Unclaimed + claim (private until claimed)**: provisioned `User` has no password,
   `Profile` visibility private; consent recorded as `PARTNER_PROVISION`; a `claimUrl`
   lets the professional set a password + accept terms → account active + publishable.
4. **New `Certification` entity** (net-new + migration). mini-mentor JobPipeline
   `ACCEPTED` maps to a `Story` ("landed role").

## Auth / security
- Reuse existing OAuth2 client_credentials (RS256/JWKS), `/api/public/v1/**` chain.
- New scope `professionals:provision`, grantable only by an ADMIN-created client.
- Cross-tenant: provisioning creates NEW tenants; population endpoints resolve the
  professional, verify `provisioned_by_client_id == token.client_id`, and run the
  write inside the professional's tenant (TenantContext swap).

## Surface
- `POST   /api/public/v1/professionals`                          (provision)
- `GET    /api/public/v1/professionals/{id}`                     (read-back)
- `POST   /api/public/v1/professionals/{id}/experiences`
- `POST   /api/public/v1/professionals/{id}/education`
- `POST   /api/public/v1/professionals/{id}/skills`              (skill by name, find-or-create)
- `POST   /api/public/v1/professionals/{id}/experiences/{expId}/projects`
- `POST   /api/public/v1/professionals/{id}/projects/{projId}/stories`
- `POST   /api/public/v1/professionals/{id}/certifications`
- `POST   /api/auth/claim`   (first-party: token → set password + accept terms → JWT)

## Out of scope (v1)
- Bulk single-payload endpoint (granular chosen); per-account API keys; incremental
  update/delete of populated rows; partner self-service client rotation.
