export interface Config {
  baseUrl: string;
  clientId: string;
  scopes: string[];
}

export function loadConfig(): Config {
  return {
    baseUrl:
      process.env.INTERVIEW_ME_BASE_URL ?? 'https://dev-apps.fhgomes.com/interviewme-app',
    clientId: process.env.INTERVIEW_ME_CLIENT_ID ?? 'interview-me-mcp-cli',
    scopes: (process.env.INTERVIEW_ME_SCOPES ?? 'profile:read profile:write jobs:read applications:read')
      .split(/\s+/)
      .filter(Boolean),
  };
}
