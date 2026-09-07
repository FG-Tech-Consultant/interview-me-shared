import apiClient from './client';

/**
 * Wave 26 (spec 018-google-oauth-signin) — API client for the linked-identities
 * endpoints. Linking is initiated via a full-page navigation (NOT this client)
 * because the OAuth2 flow is browser-redirect based.
 */

export interface LinkedIdentity {
  provider: 'google';
  linked: boolean;
  subjectMasked: string | null;
  linkedAt: string | null;
}

export const identitiesApi = {
  list: async (): Promise<LinkedIdentity[]> => {
    const response = await apiClient.get<LinkedIdentity[]>('/v1/me/identities');
    return response.data;
  },

  unlinkGoogle: async (): Promise<void> => {
    await apiClient.delete('/v1/me/identities/google');
  },
};
