import apiClient from './client';
import type {
  JobPosting,
  CreateJobPostingRequest,
  UpdateJobPostingRequest,
  AiJobDescriptionRequest,
  AiJobDescriptionResponse,
  JobTransparencyBadge,
  ReverseFitFieldsPayload,
} from '../types/jobPosting';

export interface SlugCheckResult {
  available: boolean;
  suggested: string | null;
}

/**
 * Wave 36 — engagement metrics for a single job posting.
 * Counts only; LGPD-friendly (no visitor IDs, no IPs).
 */
export interface JobMetrics {
  visits: number;
  interviews: number;
  applications: number;
  lastVisitAt: string | null;
}

export const jobPostingApi = {
  list: async (): Promise<JobPosting[]> => {
    const response = await apiClient.get<JobPosting[]>('/v1/jobs');
    return response.data;
  },

  getById: async (id: number): Promise<JobPosting> => {
    const response = await apiClient.get<JobPosting>(`/v1/jobs/${id}`);
    return response.data;
  },

  create: async (data: CreateJobPostingRequest): Promise<JobPosting> => {
    const response = await apiClient.post<JobPosting>('/v1/jobs', data);
    return response.data;
  },

  update: async (id: number, data: UpdateJobPostingRequest): Promise<JobPosting> => {
    const response = await apiClient.put<JobPosting>(`/v1/jobs/${id}`, data);
    return response.data;
  },

  delete: async (id: number): Promise<void> => {
    await apiClient.delete(`/v1/jobs/${id}`);
  },

  generateDescription: async (data: AiJobDescriptionRequest): Promise<AiJobDescriptionResponse> => {
    const response = await apiClient.post<AiJobDescriptionResponse>('/v1/jobs/ai/generate-description', data);
    return response.data;
  },

  // Wave 30 — slug check + rename
  checkSlug: async (slug: string, excludeJobId?: number): Promise<SlugCheckResult> => {
    const params: Record<string, string | number> = { slug };
    if (excludeJobId !== undefined) params.excludeJobId = excludeJobId;
    const response = await apiClient.get<SlugCheckResult>('/v1/jobs/check-slug', { params });
    return response.data;
  },

  renameSlug: async (id: number, slug: string): Promise<JobPosting> => {
    const response = await apiClient.patch<JobPosting>(`/v1/jobs/${id}/slug`, { slug });
    return response.data;
  },

  /**
   * Spec 029 / Wave 32 — live Reverse Fit Score preview. POSTs the
   * in-flight admin form state and returns the deterministic badge so
   * the live meter can update as the recruiter types. Stateless — no
   * persistence. Debounce on the calling hook.
   */
  /**
   * Wave 36 — fetch engagement metrics for a single job (visits /
   * interviews / applications). Returns 404 for cross-tenant ids.
   * Backend caches behind a 30s Caffeine TTL.
   */
  getMetrics: async (id: number): Promise<JobMetrics> => {
    const response = await apiClient.get<JobMetrics>(`/v1/jobs/${id}/metrics`);
    return response.data;
  },

  previewTransparency: async (
    payload: ReverseFitFieldsPayload & {
      salaryMin?: number | null;
      salaryMax?: number | null;
      salaryCurrency?: string | null;
      salaryPublish?: boolean | null;
    },
  ): Promise<JobTransparencyBadge> => {
    const response = await apiClient.post<JobTransparencyBadge>(
      '/v1/jobs/preview-transparency', payload,
    );
    return response.data;
  },
};
