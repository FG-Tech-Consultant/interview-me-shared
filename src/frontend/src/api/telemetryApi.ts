import apiClient from './client';

/**
 * Spec 049 — admin LLM telemetry & cost analytics client.
 *
 * Every `costUsd` / `estCostUsd` figure is an ESTIMATE at configured list prices —
 * production runs through a subscription proxy whose real marginal cost is ~0. The
 * UI must label it as such (see `telemetry.estimateDisclaimer`).
 */

export type TelemetryScope = 'tenant' | 'platform';

export interface TelemetryTotals {
  events: number;
  conversations: number;
  users: number;
  inputTokens: number;
  outputTokens: number;
  totalTokens: number;
  estCostUsd: number;
  avgLatencyMs: number;
  /** Events whose model had no price entry — their cost counted as 0. */
  unpricedEvents: number;
}

export interface ConversationStats {
  conversations: number;

  avgTokens: number;
  minTokens: number;
  maxTokens: number;
  medianTokens: number;
  p95Tokens: number;
  avgInputTokens: number;
  avgOutputTokens: number;

  avgCostUsd: number;
  minCostUsd: number;
  maxCostUsd: number;
  medianCostUsd: number;
  p95CostUsd: number;

  avgQuestions: number;
  maxQuestions: number;
  avgEventsPerConversation: number;

  avgTokensPerQuestion: number;
  avgInputTokensPerQuestion: number;
  avgOutputTokensPerQuestion: number;
  avgCostPerQuestion: number;
}

export interface ConversationRow {
  sessionId: number;
  sessionKind: string | null;
  questions: number;
  events: number;
  inputTokens: number;
  outputTokens: number;
  totalTokens: number;
  costUsd: number;
  firstEventAt: string | null;
  lastEventAt: string | null;
  models: string | null;
}

export interface BreakdownRow {
  key: string;
  events: number;
  conversations: number;
  inputTokens: number;
  outputTokens: number;
  totalTokens: number;
  costUsd: number;
  avgTokensPerEvent: number;
  avgLatencyMs: number;
}

export interface DailyPoint {
  date: string;
  events: number;
  conversations: number;
  inputTokens: number;
  outputTokens: number;
  totalTokens: number;
  costUsd: number;
}

export interface TurnEvent {
  id: number;
  turnIndex: number | null;
  requestKind: string;
  provider: string;
  model: string;
  source: string;
  inputTokens: number;
  outputTokens: number;
  totalTokens: number;
  costUsd: number;
  latencyMs: number | null;
  priced: boolean;
  createdAt: string;
}

export interface ConversationDetail {
  summary: ConversationRow;
  events: TurnEvent[];
}

export interface TelemetryOverview {
  /** The EFFECTIVE scope — may be `tenant` even when `platform` was requested. */
  scope: TelemetryScope;
  platformScopeAvailable: boolean;
  from: string;
  to: string;
  days: number;

  totals: TelemetryTotals;
  conversations: ConversationStats;

  mostExpensiveConversation: ConversationRow | null;
  cheapestConversation: ConversationRow | null;

  byRequestKind: BreakdownRow[];
  byModel: BreakdownRow[];
  byProvider: BreakdownRow[];
  bySource: BreakdownRow[];
  bySessionKind: BreakdownRow[];

  daily: DailyPoint[];
  topConversations: ConversationRow[];
}

export interface TelemetryFilters {
  days: number;
  scope?: TelemetryScope;
  kind?: string;
  model?: string;
  sessionKind?: string;
}

export interface BackfillResult {
  scanned: number;
  priced: number;
  stillUnpriced: number;
}

const params = (f: TelemetryFilters) => ({
  days: f.days,
  ...(f.scope ? { scope: f.scope } : {}),
  ...(f.kind ? { kind: f.kind } : {}),
  ...(f.model ? { model: f.model } : {}),
  ...(f.sessionKind ? { sessionKind: f.sessionKind } : {}),
});

export const telemetryApi = {
  overview: async (filters: TelemetryFilters): Promise<TelemetryOverview> => {
    const { data } = await apiClient.get<TelemetryOverview>('admin/telemetry/llm/overview', {
      params: params(filters),
    });
    return data;
  },

  conversation: async (sessionId: number, scope?: TelemetryScope): Promise<ConversationDetail> => {
    const { data } = await apiClient.get<ConversationDetail>(
      `admin/telemetry/llm/conversations/${sessionId}`,
      { params: scope ? { scope } : {} },
    );
    return data;
  },

  backfillCosts: async (): Promise<BackfillResult> => {
    const { data } = await apiClient.post<BackfillResult>('admin/telemetry/llm/backfill-costs');
    return data;
  },

  /**
   * Downloads the conversation rollup as CSV. Goes through apiClient (so the JWT
   * interceptor applies) and triggers a client-side download from the blob.
   */
  downloadCsv: async (filters: TelemetryFilters): Promise<void> => {
    const response = await apiClient.get('admin/telemetry/llm/conversations.csv', {
      params: params(filters),
      responseType: 'blob',
    });
    const url = window.URL.createObjectURL(new Blob([response.data], { type: 'text/csv' }));
    const link = document.createElement('a');
    link.href = url;
    link.setAttribute('download', `llm-conversations-${filters.days}d.csv`);
    document.body.appendChild(link);
    link.click();
    link.remove();
    window.URL.revokeObjectURL(url);
  },
};
