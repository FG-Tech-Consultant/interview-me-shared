# Interview Me MCP

> **Open source for non-commercial use** — [PolyForm Noncommercial 1.0.0](../LICENSE). Use, study,
> run, modify and share it for any non-commercial purpose; commercial use needs a separate license.
> · *PT-BR: livre para fins não comerciais; uso comercial exige licença à parte.*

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

**[PolyForm Noncommercial License 1.0.0](../LICENSE)** — © 2026 Fernando Gomes.

Non-commercial use, study, modification and sharing: yes. Commercial use: needs a separate license.
The root [`LICENSE`](../LICENSE) controls this entire repository; see the
[root README](../README.md#license) for details.
