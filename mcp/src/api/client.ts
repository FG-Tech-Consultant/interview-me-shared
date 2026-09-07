import { Config } from '../config.js';
import { clearMemoryTokens, getValidAccessToken } from '../auth/tokenStore.js';

export interface RequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  query?: Record<string, string | number | undefined>;
}

export class InterviewMeApiClient {
  constructor(private readonly config: Config) {}

  // Profile
  getProfileMe = () => this.request('/api/public/v1/profile/me');
  updateProfileMe = (body: unknown) =>
    this.request('/api/public/v1/profile/me', { method: 'PUT', body });
  rewriteBullet = (body: { bullet: string; focus: string }) =>
    this.request('/api/public/v1/profile/me/bullets/rewrite', { method: 'POST', body });

  // Jobs
  listJobs = (status?: string, page?: number) =>
    this.request('/api/public/v1/jobs', { query: { status, page } });
  getJob = (id: number) => this.request(`/api/public/v1/jobs/${id}`);

  // Applications
  listApplications = (jobId: number) =>
    this.request(`/api/public/v1/jobs/${jobId}/applications`);
  updateApplicationStatus = (id: number, status: string) =>
    this.request(`/api/public/v1/applications/${id}/status`, {
      method: 'PATCH',
      body: { status },
    });

  // Candidates
  searchCandidates = (query?: string) =>
    this.request('/api/public/v1/candidates/search', { query: { q: query } });
  revealCandidate = (id: number) =>
    this.request(`/api/public/v1/candidates/${id}`);

  async waveOverview(): Promise<unknown> {
    // Multi-call orchestration: open jobs + recent applications across them.
    // Q4 lean: last 7 days.
    const jobs = (await this.listJobs('OPEN')) as { id: number; title?: string }[];
    const list = Array.isArray(jobs) ? jobs : [];
    const enriched = await Promise.all(
      list.map(async (j) => {
        try {
          const apps = await this.listApplications(j.id);
          return { jobId: j.id, title: j.title, applications: apps };
        } catch {
          return { jobId: j.id, title: j.title, applications: [] };
        }
      }),
    );
    return {
      windowDays: 7,
      openJobs: enriched.length,
      jobs: enriched,
    };
  }

  private async request(path: string, opts: RequestOptions = {}): Promise<unknown> {
    const url = new URL(path, this.config.baseUrl);
    if (opts.query) {
      for (const [k, v] of Object.entries(opts.query)) {
        if (v !== undefined && v !== null && v !== '') {
          url.searchParams.set(k, String(v));
        }
      }
    }

    const attempt = async (token: string) => {
      return fetch(url, {
        method: opts.method ?? 'GET',
        headers: {
          Authorization: `Bearer ${token}`,
          Accept: 'application/json',
          ...(opts.body ? { 'Content-Type': 'application/json' } : {}),
        },
        body: opts.body ? JSON.stringify(opts.body) : undefined,
      });
    };

    const token = await getValidAccessToken(this.config.clientId);
    let response = await attempt(token);
    if (response.status === 401) {
      // Force a fresh refresh and retry once.
      clearMemoryTokens();
      const retryToken = await getValidAccessToken(this.config.clientId);
      response = await attempt(retryToken);
    }
    if (!response.ok) {
      const text = await response.text();
      throw new Error(`Interview Me API ${response.status}: ${text}`);
    }
    if (response.status === 204) return null;
    return response.json();
  }
}
