import apiClient from './client';

export type ByokProvider = 'openai' | 'claude' | 'gemini' | 'custom-openai';

export interface MaskedByokConfig {
  provider: ByokProvider;
  model: string;
  customBaseUrl: string | null;
  hasApiKey: boolean;
  lastTestStatus: string | null;
  lastTestAt: string | null;
  lastTestError: string | null;
  updatedAt: string | null;
}

export interface SaveByokRequest {
  provider: ByokProvider;
  model: string;
  customBaseUrl?: string | null;
  apiKey?: string | null;
}

export interface TestConnectionRequest {
  provider: ByokProvider;
  model: string;
  customBaseUrl?: string | null;
  apiKey: string;
}

export interface TestConnectionResponse {
  ok: boolean;
  latencyMs: number | null;
  sample: string | null;
  error: string | null;
}

const BASE = 'v1/ai-settings/byok';

export const byokApi = {
  getMine: async (): Promise<MaskedByokConfig | null> => {
    try {
      const response = await apiClient.get<MaskedByokConfig>(BASE);
      return response.data;
    } catch (err) {
      const status = (err as { response?: { status?: number } }).response?.status;
      if (status === 404) return null;
      throw err;
    }
  },

  save: async (data: SaveByokRequest): Promise<MaskedByokConfig> => {
    const response = await apiClient.put<MaskedByokConfig>(BASE, data);
    return response.data;
  },

  delete: async (): Promise<void> => {
    await apiClient.delete(BASE);
  },

  test: async (data: TestConnectionRequest): Promise<TestConnectionResponse> => {
    const response = await apiClient.post<TestConnectionResponse>(`${BASE}/test`, data);
    return response.data;
  },
};
