import apiClient from './client';
import type { ApplicationStatus, Lead, LeadChatMessage } from '../types/lead';

export const leadsApi = {
  list: async (status?: ApplicationStatus): Promise<Lead[]> => {
    const response = await apiClient.get<Lead[]>('/v1/leads', {
      params: status ? { status } : undefined,
    });
    return response.data;
  },

  updateStatus: async (id: number, status: ApplicationStatus): Promise<Lead> => {
    const response = await apiClient.patch<Lead>(`/v1/leads/${id}/status`, { status });
    return response.data;
  },

  getTranscript: async (id: number): Promise<LeadChatMessage[]> => {
    const response = await apiClient.get<LeadChatMessage[]>(`/v1/leads/${id}/chat`);
    return response.data;
  },
};
