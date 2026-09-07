// Wave 33 / Spec 030 — Admin CRUD client for HiringManager profiles.
import apiClient from './client';
import type {
  HiringManager,
  HiringManagerCreateRequest,
  HiringManagerUpdateRequest,
} from '../types/hiringManager';

export const hiringManagerApi = {
  list: async (): Promise<HiringManager[]> => {
    const response = await apiClient.get<HiringManager[]>('/v1/hiring-managers');
    return response.data;
  },

  get: async (id: number): Promise<HiringManager> => {
    const response = await apiClient.get<HiringManager>(`/v1/hiring-managers/${id}`);
    return response.data;
  },

  create: async (data: HiringManagerCreateRequest): Promise<HiringManager> => {
    const response = await apiClient.post<HiringManager>('/v1/hiring-managers', data);
    return response.data;
  },

  update: async (id: number, data: HiringManagerUpdateRequest): Promise<HiringManager> => {
    const response = await apiClient.put<HiringManager>(`/v1/hiring-managers/${id}`, data);
    return response.data;
  },

  delete: async (id: number): Promise<void> => {
    await apiClient.delete(`/v1/hiring-managers/${id}`);
  },
};
