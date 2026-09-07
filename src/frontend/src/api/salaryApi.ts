import apiClient from './client';
import type { SalarySuggestRequest, SalarySuggestion } from '../types/jobPosting';

/**
 * Wave 31 — salary suggestion API client.
 *
 * Used by the job-creation wizard's step 4 (`SalaryRangeInput`) to
 * pre-fill min/max from an LLM-backed estimate. BYOK transparently
 * routes through the user's key on the backend; cache bypass + 24h
 * Caffeine TTL are server-side concerns.
 */
export const salaryApi = {
  suggest: async (req: SalarySuggestRequest): Promise<SalarySuggestion> => {
    const response = await apiClient.post<SalarySuggestion>('/v1/jobs/suggest-salary', req);
    return response.data;
  },
};
