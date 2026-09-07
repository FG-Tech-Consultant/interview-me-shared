# Interview Me MCP

> **Not open source.** This repository is proprietary and source-available. You may read and study
> it to learn; you may not copy, modify, redistribute, deploy, or commercially use it. Full terms in
> the root [`LICENSE`](../LICENSE). · *PT-BR: pode ler pra aprender, não pode copiar nem usar.*

MCP server scaffold for Interview Me public APIs.

Auth model:

- Direct API and ATS integrations use OAuth2 `client_credentials` clients created in the Interview Me app at `/api-clients`.
- MCP user-delegated auth should use Authorization Code + PKCE when that server flow lands.
- Until PKCE is implemented, local development can pass an OAuth2 bearer token through `INTERVIEW_ME_ACCESS_TOKEN`.

Environment:

- `INTERVIEW_ME_BASE_URL`: defaults to `https://dev-apps.fhgomes.com/interviewme-app`
- `INTERVIEW_ME_ACCESS_TOKEN`: OAuth2 access token from `/oauth2/token`

Commands:

```bash
npm install
npm run typecheck
npm run build
INTERVIEW_ME_ACCESS_TOKEN=... npm start
```

## License

**Proprietary source-available — © 2026 Fernando Gomes / FG-Tech-Consultant. All rights reserved.**

Not open source. Read and learn: yes. Copy, modify, redistribute, deploy, or use commercially: no.
See the root [`LICENSE`](../LICENSE) — it controls this entire repository and overrides any
`"license"` value found in a `package.json`.
