import apiClient from './client';

export interface ApiClient {
  id: number;
  clientId: string;
  name: string;
  scopes: string[];
  createdAt: string;
  lastUsedAt?: string | null;
  revokedAt?: string | null;
}

export interface ApiClientCreated extends ApiClient {
  clientSecret: string;
}

export interface CreateApiClientRequest {
  name: string;
  scopes: string[];
}

export async function listApiClients(): Promise<ApiClient[]> {
  const response = await apiClient.get<ApiClient[]>('/v1/admin/api-clients');
  return response.data;
}

export async function createApiClient(request: CreateApiClientRequest): Promise<ApiClientCreated> {
  const response = await apiClient.post<ApiClientCreated>('/v1/admin/api-clients', request);
  return response.data;
}

export async function revokeApiClient(id: number): Promise<void> {
  await apiClient.delete(`/v1/admin/api-clients/${id}`);
}
