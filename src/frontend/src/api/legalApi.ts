import apiClient from './client';

/**
 * Spec 039 — legal/consent endpoints: document metadata and the two
 * forget-me variants (anonymous by browser-held tokens, authenticated by
 * JWT identity + typed e-mail confirmation).
 */

/** Spec 040 — data-driven current version of one legal document. */
export interface PolicyVersion {
  type: 'TERMS' | 'PRIVACY';
  version: number;
  effectiveFrom: string | null;
}

export interface LegalMeta {
  termsVersion: string;
  effectiveDate: string;
  contactEmail: string;
  controllerName: string;
  controllerCnpj: string;
  controllerLocation: string;
  /** Spec 040 — current Terms/Privacy versions the chat consent gate echoes back. */
  policies?: PolicyVersion[];
}

export interface ChatConsentResponse {
  accepted: boolean;
  termsVersion: number;
  privacyVersion: number;
}

export interface ForgetMeResponse {
  deletedChatSessions: number;
  deletedChatMessages: number;
  deletedLeads: number;
  deletedVisitors: number;
  deletedVisits: number;
  anonymizedConsents: number;
  /**
   * Spec 050 — RAG audit rows removed. These held the raw question, the retrieved
   * candidate context and the answer, and were not covered by forget-me before v1.90.0.
   */
  deletedRagAudits: number;
  nothingToDelete: boolean;
}

export interface LocalTrackingTokens {
  sessionTokens: string[];
  visitorTokens: string[];
}

export const getLegalMeta = async (): Promise<LegalMeta> => {
  const response = await apiClient.get<LegalMeta>('/public/legal/meta');
  return response.data;
};

/** Reads the current Terms/Privacy versions from the policy ledger (fallback: 1). */
const versionOf = (meta: LegalMeta, type: 'TERMS' | 'PRIVACY'): number =>
  meta.policies?.find((p) => p.type === type)?.version ?? 1;

/**
 * Spec 040 — records explicit ANON_CHAT consent the moment the visitor clicks
 * "Proceed" on the in-chat gate. Fetches the current versions and echoes them
 * so the backend can reject a stale acceptance (409). Returns the accepted
 * versions on success.
 */
export const acceptChatConsent = async (
  slug: string,
  visitorToken: string,
): Promise<ChatConsentResponse> => {
  const meta = await getLegalMeta();
  const response = await apiClient.post<ChatConsentResponse>(
    `/public/chat/${slug}/consent`,
    {
      visitorToken,
      termsVersion: versionOf(meta, 'TERMS'),
      privacyVersion: versionOf(meta, 'PRIVACY'),
    },
  );
  return response.data;
};

/**
 * Spec 040 — same explicit gate for the anonymous JobFit ("Test my fit") chat.
 * Records ANON_CHAT consent keyed by the client-minted visitor token, echoing
 * the current versions so the backend can reject a stale acceptance (409).
 */
export const acceptJobFitConsent = async (
  slug: string,
  visitorToken: string,
): Promise<ChatConsentResponse> => {
  const meta = await getLegalMeta();
  const response = await apiClient.post<ChatConsentResponse>(
    `/public/jobs/${slug}/consent`,
    {
      visitorToken,
      termsVersion: versionOf(meta, 'TERMS'),
      privacyVersion: versionOf(meta, 'PRIVACY'),
    },
  );
  return response.data;
};

export interface ForgetMeFeedback {
  /** Optional, volunteered follow-up e-mail (stored on the deletion audit record). */
  contactEmail?: string;
  /** Optional exit feedback. */
  reason?: string;
}

export const forgetMeAnon = async (
  tokens: LocalTrackingTokens,
  locale: string,
  feedback: ForgetMeFeedback = {},
): Promise<ForgetMeResponse> => {
  const response = await apiClient.post<ForgetMeResponse>('/public/legal/forget-me', {
    sessionTokens: tokens.sessionTokens,
    visitorTokens: tokens.visitorTokens,
    locale,
    contactEmail: feedback.contactEmail || undefined,
    reason: feedback.reason || undefined,
  });
  return response.data;
};

export const forgetMeAuthed = async (
  tokens: LocalTrackingTokens,
  confirmEmail: string,
  locale: string,
  feedback: ForgetMeFeedback = {},
): Promise<ForgetMeResponse> => {
  const response = await apiClient.post<ForgetMeResponse>('/v1/consent/forget-me', {
    sessionTokens: tokens.sessionTokens,
    confirmEmail,
    locale,
    contactEmail: feedback.contactEmail || undefined,
    reason: feedback.reason || undefined,
  });
  return response.data;
};

/**
 * Tracking tokens this browser holds, matching the real storage keys used by
 * the widgets:
 *  - localStorage `chat_session_<slug>`      — public profile chat session (useChat.ts)
 *  - sessionStorage `jobFitChat:<slug>`      — job-fit chat state JSON with `sessionToken` (JobFitChatWidget)
 *  - sessionStorage `im-visit-session-token` — anonymous job-page visit session (PublicJobPage)
 *  - sessionStorage `visitor_token_<slug>`   — identify-flow visitor token (ChatWidget)
 */
export const collectLocalTrackingTokens = (): LocalTrackingTokens => {
  const sessionTokens: string[] = [];
  const visitorTokens: string[] = [];

  for (let i = 0; i < localStorage.length; i += 1) {
    const key = localStorage.key(i);
    if (!key) continue;
    if (key.startsWith('chat_session_')) {
      const value = localStorage.getItem(key);
      if (value) sessionTokens.push(value);
    }
  }

  for (let i = 0; i < sessionStorage.length; i += 1) {
    const key = sessionStorage.key(i);
    if (!key) continue;
    if (key.startsWith('jobFitChat:')) {
      try {
        const parsed = JSON.parse(sessionStorage.getItem(key) ?? '{}');
        if (parsed?.sessionToken) sessionTokens.push(String(parsed.sessionToken));
      } catch {
        // corrupt state — nothing to collect from this key
      }
    }
    if (key === 'im-visit-session-token') {
      const value = sessionStorage.getItem(key);
      if (value) sessionTokens.push(value);
    }
    if (key.startsWith('visitor_token_')) {
      const value = sessionStorage.getItem(key);
      if (value) visitorTokens.push(value);
    }
  }

  return {
    sessionTokens: [...new Set(sessionTokens)],
    visitorTokens: [...new Set(visitorTokens)],
  };
};

/** Clears the browser-side copies of the tokens after a successful forget-me. */
export const clearLocalTrackingTokens = (): void => {
  const localKeys: string[] = [];
  for (let i = 0; i < localStorage.length; i += 1) {
    const key = localStorage.key(i);
    if (key && key.startsWith('chat_session_')) localKeys.push(key);
  }
  localKeys.forEach((k) => localStorage.removeItem(k));

  const sessionKeys: string[] = [];
  for (let i = 0; i < sessionStorage.length; i += 1) {
    const key = sessionStorage.key(i);
    if (
      key &&
      (key.startsWith('jobFitChat:') ||
        key === 'im-visit-session-token' ||
        key.startsWith('visitor_token_') ||
        key.startsWith('im-visited-job-'))
    ) {
      sessionKeys.push(key);
    }
  }
  sessionKeys.forEach((k) => sessionStorage.removeItem(k));
};
