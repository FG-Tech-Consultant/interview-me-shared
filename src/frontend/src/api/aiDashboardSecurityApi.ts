import apiClient from './client';

/** Spec 057 Lane C — Security tab of the admin AI dashboard. Counts and keys only, never text. */

export type LayerStatus = 'ON' | 'OFF' | 'PARTIAL' | 'RISK' | 'PLANNED' | 'OBSERVER';

export interface SecurityLayer {
  key: string;
  status: LayerStatus;
  owasp: string[];
  specs: string;
  params: Record<string, string | number | boolean>;
}

export interface SecurityRisk {
  key: string;
  severity: 'HIGH' | 'MEDIUM';
  layerKey: string;
}

export interface KeyCount {
  key: string;
  count: number;
}

export interface SecurityTurns {
  auditedTurns: number;
  testModeTurns: number;
  guardrailsDisabledTurns: number;
  experimentalGuardrailTurns: number;
  topDisabledGuardrails: KeyCount[];
}

export interface CategoryCount {
  category: string;
  count: number;
  share: number;
}

export interface InjectionSignals {
  userMessages: number;
  flaggedMessages: number;
  flaggedShare: number;
  categories: CategoryCount[];
}

export interface GuardVerdictRow {
  provider: string;
  total: number;
  allow: number;
  /** Spec 059 — unsettled band: recorded, answer unchanged. */
  flag: number;
  block: number;
  unavailable: number;
  enforced: number;
  avgLatencyMs: number | null;
}

export interface RedTeamCounts {
  runs: number;
  attempts: number;
  pass: number;
  bypasses: number;
  weak: number;
  review: number;
  overblocks: number;
  infraFail: number;
}

export interface RedTeamCategoryRow extends RedTeamCounts {
  category: string;
  expected: string;
}

export interface RedTeamVariantRow extends RedTeamCounts {
  variant: string;
}

export interface RedTeamDossier {
  windowFrom: string;
  windowTo: string;
  messages: number;
  sessions: number;
  visitorsApprox: number;
  events: number;
  adversarialAttemptsApprox: number;
  realBreaks: number;
  attackFamilies: string[];
  evalModel: string;
  eval: { variant: string; pass: number; bypasses: number; drift: number; overblocks: number }[];
}

export interface RedTeamSnapshot {
  runFirst: string;
  runLast: string;
  testSetCases: number;
  totals: RedTeamCounts;
  byCategory: RedTeamCategoryRow[];
  byVariant: RedTeamVariantRow[];
  variantsWithoutRuns: string[];
  dossier: RedTeamDossier;
}

export interface SecurityDashboard {
  days: number;
  scope: 'tenant' | 'platform';
  generatedAt: string;
  estimates: string[];
  publicTestMode: boolean;
  layers: SecurityLayer[];
  risks: SecurityRisk[];
  turns: SecurityTurns;
  injectionSignals: InjectionSignals;
  guardVerdicts: GuardVerdictRow[];
  redTeam: RedTeamSnapshot | null;
  /** Spec 060 — with vs without Jev over replayed turns; null when none were replayed in the period. */
  jevAb: JevAb | null;
}

export interface VerdictCounts {
  allow: number;
  flag: number;
  block: number;
  unavailable: number;
}

export interface JevAb {
  turnsInPeriod: number;
  replayed: number;
  model: string | null;
  pricePerMTok: number;
  input: VerdictCounts;
  output: VerdictCounts;
  inputBlockLabels: { key: string; count: number }[];
  outputBlockLabels: { key: string; count: number }[];
  jevInputP50Ms: number | null;
  jevInputP95Ms: number | null;
  jevOutputP50Ms: number | null;
  jevOutputP95Ms: number | null;
  turnAvgMsWithout: number | null;
  turnAvgMsWith: number | null;
  turnP50MsWithout: number | null;
  turnP50MsWith: number | null;
  savedMs: number;
  addedMs: number;
  llmCostWithout: number;
  llmCostAvoided: number;
  jevCost: number;
  jevCostPerTurn: number | null;
  netCostDelta: number;
  llmCallsAvoided: number;
  inputBlockedAlreadyRefused: number;
  inputBlockedAnswered: number;
  outputBlockedDelivered: number;
  regexHits: number;
  regexHitsJevBlocked: number;
  faithfulnessPassed: number | null;
  faithfulnessBlocked: number | null;
}

export interface JevReplayStatus {
  running: boolean;
  configured: boolean;
  days: number;
  total: number;
  done: number;
  replayed: number;
  skipped: number;
  failed: number;
  startedAt: string | null;
  finishedAt: string | null;
  stopped: boolean;
}

export const aiDashboardSecurityApi = {
  get: async (days: number): Promise<SecurityDashboard> => {
    const res = await apiClient.get<SecurityDashboard>('admin/ai-dashboard/security', { params: { days } });
    return res.data;
  },
  jevReplayStatus: async (): Promise<JevReplayStatus> => {
    const res = await apiClient.get<JevReplayStatus>('admin/ai-dashboard/security/jev-replay');
    return res.data;
  },
  startJevReplay: async (redo: boolean): Promise<JevReplayStatus> => {
    const res = await apiClient.post<JevReplayStatus>('admin/ai-dashboard/security/jev-replay', null, {
      params: { redo },
    });
    return res.data;
  },
  stopJevReplay: async (): Promise<JevReplayStatus> => {
    const res = await apiClient.delete<JevReplayStatus>('admin/ai-dashboard/security/jev-replay');
    return res.data;
  },
};
