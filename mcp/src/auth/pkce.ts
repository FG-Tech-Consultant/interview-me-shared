import { createHash, randomBytes } from 'node:crypto';
import { createServer } from 'node:http';
import { AddressInfo } from 'node:net';
import open from 'open';

export interface PkcePair {
  verifier: string;
  challenge: string;
}

export function createPkcePair(): PkcePair {
  // RFC 7636 §4.1: 43-128 chars from [A-Z][a-z][0-9]-._~. base64url of 32
  // random bytes is 43 chars and matches the allowed set.
  const verifier = randomBytes(32).toString('base64url');
  const challenge = createHash('sha256').update(verifier).digest('base64url');
  return { verifier, challenge };
}

export interface TokenSet {
  accessToken: string;
  refreshToken: string;
  expiresAt: number; // epoch ms
  scope: string;
  baseUrl: string;
}

export interface LoginOptions {
  baseUrl: string;
  clientId: string;
  scopes: string[];
}

/**
 * PKCE login: spawns a localhost HTTP server, opens the system browser to
 * /oauth2/authorize, waits for the redirect callback, exchanges the code at
 * /oauth2/token, returns the token set. Idempotent — caller is responsible
 * for persisting tokens (see auth/keyring.ts).
 */
export async function loginWithPkce(opts: LoginOptions): Promise<TokenSet> {
  const { verifier, challenge } = createPkcePair();
  const state = randomBytes(16).toString('base64url');

  const { code, redirectUri } = await captureAuthorizationCode({
    baseUrl: opts.baseUrl,
    clientId: opts.clientId,
    scopes: opts.scopes,
    challenge,
    state,
  });

  const tokenResponse = await exchangeCode({
    baseUrl: opts.baseUrl,
    code,
    codeVerifier: verifier,
    redirectUri,
    clientId: opts.clientId,
  });

  const expiresAt = Date.now() + tokenResponse.expires_in * 1000;
  return {
    accessToken: tokenResponse.access_token,
    refreshToken: tokenResponse.refresh_token,
    expiresAt,
    scope: tokenResponse.scope ?? opts.scopes.join(' '),
    baseUrl: opts.baseUrl,
  };
}

interface AuthorizeResult {
  code: string;
  redirectUri: string;
}

interface CaptureOptions {
  baseUrl: string;
  clientId: string;
  scopes: string[];
  challenge: string;
  state: string;
}

async function captureAuthorizationCode(opts: CaptureOptions): Promise<AuthorizeResult> {
  return new Promise((resolve, reject) => {
    let redirectUri = '';
    const server = createServer((req, res) => {
      try {
        const url = new URL(req.url ?? '/', `http://${req.headers.host}`);
        if (url.pathname !== '/callback') {
          res.writeHead(404).end();
          return;
        }
        const error = url.searchParams.get('error');
        if (error) {
          res.writeHead(400, { 'Content-Type': 'text/html' }).end(
            `<html><body><h2>Authorization failed</h2><p>${escapeHtml(error)}</p></body></html>`,
          );
          server.close();
          reject(new Error(`OAuth2 authorize error: ${error}`));
          return;
        }
        const receivedState = url.searchParams.get('state');
        if (receivedState !== opts.state) {
          res.writeHead(400, { 'Content-Type': 'text/html' }).end(
            `<html><body><h2>State mismatch</h2></body></html>`,
          );
          server.close();
          reject(new Error('State mismatch — possible CSRF'));
          return;
        }
        const code = url.searchParams.get('code');
        if (!code) {
          res.writeHead(400, { 'Content-Type': 'text/html' }).end(
            `<html><body><h2>Missing code</h2></body></html>`,
          );
          server.close();
          reject(new Error('Missing code parameter in callback'));
          return;
        }
        res.writeHead(200, { 'Content-Type': 'text/html' }).end(
          '<html><body><h2>Logged in successfully.</h2><p>You can close this window and return to the terminal.</p></body></html>',
        );
        server.close();
        resolve({ code, redirectUri });
      } catch (err) {
        reject(err);
      }
    });

    server.listen(0, '127.0.0.1', () => {
      const addr = server.address() as AddressInfo;
      const port = addr.port;
      redirectUri = `http://127.0.0.1:${port}/callback`;
      const authorizeUrl = new URL('/oauth2/authorize', opts.baseUrl);
      authorizeUrl.searchParams.set('response_type', 'code');
      authorizeUrl.searchParams.set('client_id', opts.clientId);
      authorizeUrl.searchParams.set('redirect_uri', redirectUri);
      authorizeUrl.searchParams.set('code_challenge', opts.challenge);
      authorizeUrl.searchParams.set('code_challenge_method', 'S256');
      authorizeUrl.searchParams.set('scope', opts.scopes.join(' '));
      authorizeUrl.searchParams.set('state', opts.state);

      // The /oauth2/authorize endpoint requires first-party login; without a
      // browser-side session, the SPA redirects to /login?return_to=… and
      // back. The user always lands in the browser flow.
      const loginUrl = new URL('/login', opts.baseUrl);
      loginUrl.searchParams.set('return_to', authorizeUrl.pathname + authorizeUrl.search);

      console.error(`Opening browser for login: ${loginUrl.toString()}`);
      open(loginUrl.toString()).catch((err) => {
        console.error('Failed to open browser automatically:', err);
        console.error('Please open this URL manually:', loginUrl.toString());
      });
    });

    server.on('error', reject);

    // 5-minute timeout
    setTimeout(() => {
      server.close();
      reject(new Error('Login timed out after 5 minutes'));
    }, 5 * 60 * 1000);
  });
}

interface ExchangeOptions {
  baseUrl: string;
  code: string;
  codeVerifier: string;
  redirectUri: string;
  clientId: string;
}

interface TokenResponse {
  access_token: string;
  refresh_token: string;
  expires_in: number;
  token_type: string;
  scope?: string;
}

async function exchangeCode(opts: ExchangeOptions): Promise<TokenResponse> {
  const params = new URLSearchParams({
    grant_type: 'authorization_code',
    code: opts.code,
    code_verifier: opts.codeVerifier,
    redirect_uri: opts.redirectUri,
    client_id: opts.clientId,
  });
  const response = await fetch(new URL('/oauth2/token', opts.baseUrl), {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: params.toString(),
  });
  if (!response.ok) {
    const body = await response.text();
    throw new Error(`Token exchange failed: ${response.status} ${body}`);
  }
  return (await response.json()) as TokenResponse;
}

export async function refreshAccessToken(
  baseUrl: string,
  clientId: string,
  refreshToken: string,
): Promise<TokenResponse> {
  const params = new URLSearchParams({
    grant_type: 'refresh_token',
    refresh_token: refreshToken,
    client_id: clientId,
  });
  const response = await fetch(new URL('/oauth2/token', baseUrl), {
    method: 'POST',
    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: params.toString(),
  });
  if (!response.ok) {
    const body = await response.text();
    throw new Error(`Refresh failed: ${response.status} ${body}`);
  }
  return (await response.json()) as TokenResponse;
}

function escapeHtml(s: string): string {
  return s.replace(/[&<>"']/g, (c) => {
    switch (c) {
      case '&':
        return '&amp;';
      case '<':
        return '&lt;';
      case '>':
        return '&gt;';
      case '"':
        return '&quot;';
      default:
        return '&#39;';
    }
  });
}
