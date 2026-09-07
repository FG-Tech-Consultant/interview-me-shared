import axios from 'axios';

// /oauth2/* lives outside the /api prefix — separate axios instance so we
// don't accidentally inherit /api/v1/me/granted-clients's interceptors.
//
// Keeps the same JWT-auth pattern (localStorage token) but does NOT trigger
// the global 401 redirect — the consent page owns its own error UI.
const oauth2Client = axios.create({
  baseURL: import.meta.env.BASE_URL,
  headers: { 'Content-Type': 'application/json' },
});

oauth2Client.interceptors.request.use((config) => {
  const token = localStorage.getItem('token');
  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

export interface ConsentContext {
  authorize_id: string;
  client_id: string;
  client_name: string;
  scopes: string[];
}

export const oauth2Api = {
  async getConsentContext(authorizeId: string): Promise<ConsentContext> {
    const response = await oauth2Client.get<ConsentContext>(
      `oauth2/consent?authorize_id=${encodeURIComponent(authorizeId)}`,
    );
    return response.data;
  },
  async approve(authorizeId: string, remember30d: boolean): Promise<{ redirect: string }> {
    const response = await oauth2Client.post<{ redirect: string }>(
      'oauth2/consent/approve',
      { authorize_id: authorizeId, remember_30d: remember30d },
    );
    return response.data;
  },
  async deny(authorizeId: string): Promise<{ redirect: string }> {
    const response = await oauth2Client.post<{ redirect: string }>(
      'oauth2/consent/deny',
      { authorize_id: authorizeId },
    );
    return response.data;
  },
};

export interface GrantedClient {
  clientId: string;
  clientName: string;
  scopes: string[];
  grantedAt: string;
  expiresAt: string | null;
}

import apiClient from './client';

export const grantedClientsApi = {
  async list(): Promise<GrantedClient[]> {
    const response = await apiClient.get<GrantedClient[]>('/v1/me/granted-clients');
    return response.data;
  },
  async revoke(clientId: string): Promise<void> {
    await apiClient.delete(`/v1/me/granted-clients/${encodeURIComponent(clientId)}`);
  },
};
