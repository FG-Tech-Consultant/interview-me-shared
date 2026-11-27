import apiClient from './client';

/**
 * Spec 057 Lane A — Costs tab of the admin AI dashboard.
 *
 * Money figures are API list-price equivalents in USD (chat runs on subscription proxies,
 * marginal cost ~0). `estimates` says, in words, which figures are estimated and why.
 */

export type CostsScope = 'tenant' | 'platform';

export interface CostsTotals {
  /** Answered chat turns (distinct session + turn). */
  messages: number;
  conversations: number;
  totalCostUsd: number;
  avgCostPerConversation: number;
  avgMessagesPerConversation: number;
  /** Per answered turn. */
  avgInputTokens: number;
  avgOutputTokens: number;
  avgLatencyMs: number;
}

export interface CostsStrategyRow {
  strategy: string;
  turns: number;
  sharePct: number;
  avgCostUsd: number;
  avgTotalMs: number;
  p90TotalMs: number;
  avgInputTokens: number;
  avgOutputTokens: number;
}

export interface CostsStageRow {
  stage: string;
  samples: number;
  avgMs: number;
  p50Ms: number;
  p90Ms: number;
  /** Part of the summed stage time, 0..100. */
  sharePct: number;
  /** Null: the trace records cost per turn, not per stage. */
  costUsd: number | null;
}

export interface CostsModelRow {
  provider: string;
  model: string;
  calls: number;
  inputTokens: number;
  outputTokens: number;
  costUsd: number;
  /** True when cost/tokens come from a calibration, not from what was stored (Codex). */
  estimated: boolean;
}

export interface CostsDailyRow {
  date: string;
  messages: number;
  costUsd: number;
}

export interface CostsDashboard {
  days: number;
  scope: CostsScope;
  generatedAt: string;
  estimates: string[];
  totals: CostsTotals;
  byStrategy: CostsStrategyRow[];
  byStage: CostsStageRow[];
  byModel: CostsModelRow[];
  daily: CostsDailyRow[];
}

export const aiDashboardCostsApi = {
  async get(days: number): Promise<CostsDashboard> {
    const { data } = await apiClient.get<CostsDashboard>('admin/ai-dashboard/costs', {
      params: { days },
    });
    return data;
  },
};
