import apiClient from './client';
import type { RecruiterContactRequest, RecruiterContactResponse } from '../types/recruiterContact';

export const recruiterContactApi = {
  contactCandidate: async (
    candidateSlug: string,
    payload: RecruiterContactRequest
  ): Promise<RecruiterContactResponse> => {
    const response = await apiClient.post<RecruiterContactResponse>(
      `/v1/recruiter/contact/${candidateSlug}`,
      payload
    );
    return response.data;
  },
};
