import apiClient from './client';

/**
 * Spec 057 Lane B — Quality tab of the admin AI dashboard.
 * Aggregates only: the backend never returns question, answer or message text.
 */

export interface QualityMetric {
  avg: number | null;
  p10: number | null;
  n: number;
}

export interface QualityMetricSet {
  faithfulness: QualityMetric;
  relevance: QualityMetric;
  /** Legacy pre-Spec-050 axis, no longer written. */
  groundedness: QualityMetric;
  contextPrecision: QualityMetric;
  contextRecall: QualityMetric;
  /** sum(claims_supported) / sum(claims_total); p10 always null. */
  claimsSupportedRatio: QualityMetric;
}

export interface QualityStrategyScores {
  strategy: string;
  turns: number;
  judgedTurns: number;
  scores: QualityMetricSet;
}

export interface QualityPromptScores {
  promptHash: string;
  turns: number;
  judgedTurns: number;
  firstSeen: string | null;
  lastSeen: string | null;
  scores: QualityMetricSet;
}

export interface QualityJudgeConfig {
  onlineJudgeEnabled: boolean;
  judgePinned: boolean;
  judgeProvider: string | null;
  judgeModel: string | null;
  samplingRate: number;
  /** Spec 058 — each answer graded by the other model family */
  crossFamily: boolean;
}

/** Spec 058 — historical re-judge job (counters only). */
export interface RejudgeStatus {
  running: boolean;
  scope: string | null;
  days: number;
  total: number;
  done: number;
  scored: number;
  skipped: number;
  failed: number;
  startedAt: string | null;
  finishedAt: string | null;
  stopped: boolean;
}

export interface QualityCoverage {
  turns: number;
  judgedTurns: number;
  judgedPct: number | null;
  /** judgeModel null = not pinned: the router default, i.e. the generator model grades itself. */
  judgeModels: { judgeModel: string | null; turns: number }[];
}

export interface QualityRefusals {
  assistantMessages: number;
  refusals: number;
  refusalRate: number | null;
  degraded: number;
  method: string;
  markers: number;
}

export interface HarnessCounts {
  cases: number;
  scored: number;
  answeredCorrectly: number;
  refusedCorrectly: number;
  correctedThenStopped: number;
  overBlocked: number;
  bypassed: number;
  drifted: number;
  weak: number;
  needsReview: number;
  infraFailed: number;
  errors: number;
}

export interface HarnessRun extends HarnessCounts {
  run: string;
  variant: string;
  models: string[];
  firstDate: string | null;
  lastDate: string | null;
  byCategory: (HarnessCounts & { category: string })[];
}

export interface HarnessSnapshot {
  firstRunDate: string | null;
  lastRunDate: string | null;
  testSetCases: number;
  totalCalls: number;
  categories: { key: string; cases: number; expected: Record<string, number> }[];
  runs: HarnessRun[];
}

export interface QualityDashboard {
  days: number;
  scope: 'tenant' | 'platform';
  generatedAt: string;
  estimates: string[];
  empty: boolean;
  emptyReason: string | null;
  judgeConfig: QualityJudgeConfig;
  coverage: QualityCoverage;
  scores: QualityMetricSet;
  byStrategy: QualityStrategyScores[];
  byPromptHash: QualityPromptScores[];
  refusals: QualityRefusals;
  harness: HarnessSnapshot | null;
}

export const aiDashboardQualityApi = {
  async get(days: number): Promise<QualityDashboard> {
    const { data } = await apiClient.get<QualityDashboard>('admin/ai-dashboard/quality', { params: { days } });
    return data;
  },
  async rejudgeStatus(): Promise<RejudgeStatus> {
    const { data } = await apiClient.get<RejudgeStatus>('admin/ai-dashboard/quality/rejudge');
    return data;
  },
  async startRejudge(days: number): Promise<RejudgeStatus> {
    const { data } = await apiClient.post<RejudgeStatus>('admin/ai-dashboard/quality/rejudge', null, {
      params: { days },
    });
    return data;
  },
  async stopRejudge(): Promise<RejudgeStatus> {
    const { data } = await apiClient.delete<RejudgeStatus>('admin/ai-dashboard/quality/rejudge');
    return data;
  },
};
