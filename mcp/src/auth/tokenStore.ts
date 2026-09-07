import { loadTokens, saveTokens } from './keyring.js';
import { refreshAccessToken, TokenSet } from './pkce.js';

const REFRESH_BEFORE_MS = 60_000;

let memoryCache: TokenSet | null = null;

export async function getTokens(): Promise<TokenSet | null> {
  if (memoryCache) return memoryCache;
  memoryCache = await loadTokens();
  return memoryCache;
}

export async function setTokens(tokens: TokenSet): Promise<void> {
  memoryCache = tokens;
  await saveTokens(tokens);
}

export function clearMemoryTokens(): void {
  memoryCache = null;
}

/**
 * Returns a fresh access token, auto-refreshing if the cached one is within
 * REFRESH_BEFORE_MS of expiry. Throws if no tokens are available.
 */
export async function getValidAccessToken(clientId: string): Promise<string> {
  const tokens = await getTokens();
  if (!tokens) {
    throw new Error('Not logged in. Run: interview-me-mcp login');
  }
  if (tokens.expiresAt - Date.now() > REFRESH_BEFORE_MS) {
    return tokens.accessToken;
  }
  // Rotate
  const fresh = await refreshAccessToken(tokens.baseUrl, clientId, tokens.refreshToken);
  const updated: TokenSet = {
    accessToken: fresh.access_token,
    refreshToken: fresh.refresh_token,
    expiresAt: Date.now() + fresh.expires_in * 1000,
    scope: fresh.scope ?? tokens.scope,
    baseUrl: tokens.baseUrl,
  };
  await setTokens(updated);
  return updated.accessToken;
}
