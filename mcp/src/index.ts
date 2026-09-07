#!/usr/bin/env node
import { StdioServerTransport } from '@modelcontextprotocol/sdk/server/stdio.js';
import { loadConfig } from './config.js';
import { InterviewMeApiClient } from './api/client.js';
import { createServer } from './server.js';
import { loginWithPkce } from './auth/pkce.js';
import { clearTokens, loadTokens } from './auth/keyring.js';
import { setTokens } from './auth/tokenStore.js';

const HELP = `interview-me-mcp — InterviewMe MCP server

Commands:
  interview-me-mcp                 Run the stdio MCP server (default)
  interview-me-mcp login           Authenticate via PKCE in your browser
  interview-me-mcp logout          Clear stored tokens from the OS keyring
  interview-me-mcp --help          Print this help text

Environment variables:
  INTERVIEW_ME_BASE_URL   Defaults to https://dev-apps.fhgomes.com/interviewme-app
  INTERVIEW_ME_CLIENT_ID  Defaults to interview-me-mcp-cli
  INTERVIEW_ME_SCOPES     Space-separated, defaults to "profile:read profile:write jobs:read applications:read"
`;

async function main() {
  const args = process.argv.slice(2);
  const command = args[0];

  if (command === '--help' || command === '-h' || command === 'help') {
    process.stdout.write(HELP);
    process.exit(0);
  }

  const config = loadConfig();

  if (command === 'login') {
    const tokens = await loginWithPkce({
      baseUrl: config.baseUrl,
      clientId: config.clientId,
      scopes: config.scopes,
    });
    await setTokens(tokens);
    process.stderr.write('Logged in. Token stored in OS keyring.\n');
    process.exit(0);
  }

  if (command === 'logout') {
    await clearTokens();
    process.stderr.write('Logged out. Run interview-me-mcp login to re-authenticate.\n');
    process.exit(0);
  }

  // Default: stdio MCP server. Verify tokens exist; print friendly error if not.
  const tokens = await loadTokens();
  if (!tokens) {
    process.stderr.write('Not logged in. Run: interview-me-mcp login\n');
    process.exit(1);
  }

  const api = new InterviewMeApiClient(config);
  const server = createServer(api);
  await server.connect(new StdioServerTransport());
}

main().catch((err) => {
  process.stderr.write(`interview-me-mcp error: ${err instanceof Error ? err.message : String(err)}\n`);
  process.exit(1);
});
