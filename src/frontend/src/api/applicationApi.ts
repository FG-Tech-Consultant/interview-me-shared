import apiClient from './client';

export interface JobApplicationResponse {
  id: number;
  jobPostingId: number;
  jobSlug: string;
  jobTitle: string;
  status: string;
  source: string;
  alreadyExisted: boolean;
  createdAt: string;
}

export const applicationApi = {
  applyToJob: async (slug: string): Promise<JobApplicationResponse> => {
    const response = await apiClient.post<JobApplicationResponse>(`/v1/jobs/${slug}/apply`);
    return response.data;
  },
};
