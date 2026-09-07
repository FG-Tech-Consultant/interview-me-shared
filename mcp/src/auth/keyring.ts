import { TokenSet } from './pkce.js';

const SERVICE = 'interview-me-mcp';
const ACCOUNT = 'default';

interface KeytarLike {
  setPassword(service: string, account: string, password: string): Promise<void>;
  getPassword(service: string, account: string): Promise<string | null>;
  deletePassword(service: string, account: string): Promise<boolean>;
}

let keytarCache: KeytarLike | null | undefined;

async function getKeytar(): Promise<KeytarLike | null> {
  if (keytarCache !== undefined) return keytarCache;
  try {
    const mod = (await import('keytar')) as unknown as { default?: KeytarLike } & KeytarLike;
    keytarCache = (mod.default ?? mod) as KeytarLike;
  } catch {
    // keytar can fail to load on headless Linux without libsecret. Spec 017 R-8:
    // print actionable error from caller, fall back to env-var token.
    keytarCache = null;
  }
  return keytarCache;
}

export async function saveTokens(tokens: TokenSet): Promise<void> {
  const kt = await getKeytar();
  if (!kt) {
    throw new Error(
      'OS keyring is not available (libsecret missing on Linux?). Tokens cannot be persisted.',
    );
  }
  await kt.setPassword(SERVICE, ACCOUNT, JSON.stringify(tokens));
}

export async function loadTokens(): Promise<TokenSet | null> {
  const kt = await getKeytar();
  if (!kt) return null;
  const raw = await kt.getPassword(SERVICE, ACCOUNT);
  if (!raw) return null;
  try {
    return JSON.parse(raw) as TokenSet;
  } catch {
    return null;
  }
}

export async function clearTokens(): Promise<boolean> {
  const kt = await getKeytar();
  if (!kt) return false;
  return kt.deletePassword(SERVICE, ACCOUNT);
}
