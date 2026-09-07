import axios from 'axios';
import i18n from '../i18n';
import apiClient from './client';
import type {
  PublicJobPosting,
  JobFitChatRequest,
  JobFitChatResponse,
} from '../types/publicJob';

const publicClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: { 'Content-Type': 'application/json' },
});

// Agent A — propagate the user's i18n choice (which may differ from the
// browser's Accept-Language default) so the backend LocaleResolverService
// can localize LLM-generated text. We override the header axios would
// otherwise omit from CORS-style requests; for same-origin POSTs the
// browser also sets one but i18next.language is the source of truth
// after a manual language toggle.
publicClient.interceptors.request.use((config) => {
  const lang = i18n.language || 'en';
  config.headers = config.headers ?? {};
  config.headers['Accept-Language'] = lang;
  return config;
});

export const publicJobApi = {
  getJob: async (slug: string): Promise<PublicJobPosting> => {
    const response = await publicClient.get<PublicJobPosting>(`/public/jobs/${slug}`);
    return response.data;
  },

  jobFitChat: async (slug: string, payload: JobFitChatRequest): Promise<JobFitChatResponse> => {
    const response = await publicClient.post<JobFitChatResponse>(
      `/public/jobs/${slug}/chat`,
      payload
    );
    return response.data;
  },

  fitFromProfile: async (slug: string): Promise<JobFitChatResponse> => {
    const response = await apiClient.post<JobFitChatResponse>(`/v1/jobs/${slug}/fit-from-profile`);
    return response.data;
  },

  /**
   * Wave 36 — best-effort anonymous visit recording. Idempotent per
   * sessionToken (server enforces (job_id, session_token) uniqueness).
   * Failures are silently swallowed — visit telemetry must never break
   * the public page render.
   */
  recordVisit: async (slug: string, sessionToken: string): Promise<void> => {
    try {
      await publicClient.post(`/public/jobs/${slug}/visit`, { sessionToken });
    } catch {
      // ignore — visit logging is best-effort
    }
  },
};
