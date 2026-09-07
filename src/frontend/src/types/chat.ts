/** Spec 042 — RAG pipeline generations selectable in test mode (?test_mode=true). */
export const RAG_STRATEGIES = [
  'SIMPLE',
  'HYBRID',
  'HYBRID_RERANK',
  'HYBRID_GRAPH_RERANK',
  'ADVANCED_FULL',
] as const;

export type RagStrategy = (typeof RAG_STRATEGIES)[number];

/**
 * Spec 043 — selector options in the test-mode console. 'DEFAULT' inspects the
 * production pipeline (sends no explicit strategy, debug=true).
 */
export const SELECTABLE_STRATEGIES = ['DEFAULT', ...RAG_STRATEGIES] as const;
export type SelectableStrategy = (typeof SELECTABLE_STRATEGIES)[number];

/**
 * Spec 045 — guardrail blocks that can be individually toggled OFF in test mode
 * (for talks/demos + behavioral testing). Order = display order. Mirrors the
 * backend keys gated in ChatService.buildSystemPrompt.
 */
export const GUARDRAIL_KEYS = [
  'role',
  'instructions',
  'scope',
  'blockedTopics',
  'personalData',
  'offTopic',
  'antiInjection',
  'contextOnly',
  'noMarkdown',
] as const;
export type GuardrailKey = (typeof GUARDRAIL_KEYS)[number];

/** Spec 042 — content-free retrieval telemetry echoed back in test mode. */
export interface RagDebugInfo {
  strategy: string;
  retrievalMs: number;
  contextChars: number;
}

/**
 * Spec 044 — a single RAG pipeline stage completion, streamed live in test mode
 * (SSE) as each stage finishes. Content-free (timings + provider only).
 */
export interface StageEvent {
  key: string;
  label: string;
  ms: number;
  ordinal: number;
  provider?: string | null;
}

// ---- Spec 043 — full RAG pipeline trace (test-mode console) ----

export interface RagDocRef {
  type: string;
  id: number | null;
  snippet: string;
  bm25Rank: number | null;
  vectorRank: number | null;
  rrfScore: number | null;
  rerankScore: number | null;
}

export interface RagTokenBreakdown {
  system: number | null;
  context: number | null;
  history: number | null;
  user: number | null;
}

export interface RagFinalPrompt {
  text: string | null;
  chars: number | null;
  tokens: number | null;
  breakdown: RagTokenBreakdown | null;
}

export interface RagCostEstimate {
  inputUsd: number | null;
  outputUsd: number | null;
  totalUsd: number | null;
  pricingModel: string | null;
  unpriced: boolean;
}

export interface RagGraph {
  mentionedSkills: string[];
  relatedSkills: string[];
  domains: string[];
}

export interface RagCompression {
  beforeChars: number | null;
  afterChars: number | null;
  beforeText: string | null;
  afterText: string | null;
}

export interface RagHistoryMsg {
  role: string;
  content: string;
}

export interface RagLlmMeta {
  provider: string | null;
  model: string | null;
  latencyMs: number | null;
  inputTokens: number | null;
  outputTokens: number | null;
  totalTokens: number | null;
  estInputTokens: number | null;
  inputEstimated: boolean;
  answer: string | null;
}

export interface RagTrace {
  ref: string | null;
  strategy: string;
  resolvedPath: string | null;
  fallbackUsed: boolean;
  fallbackReason: string | null;
  multiQueryVariants: string[] | null;
  hydeUsed: boolean;
  hydeText: string | null;
  vectorResults: RagDocRef[] | null;
  lexicalResults: RagDocRef[] | null;
  preRerank: RagDocRef[] | null;
  postRerank: RagDocRef[] | null;
  graph: RagGraph | null;
  compression: RagCompression | null;
  history: RagHistoryMsg[] | null;
  finalPrompt: RagFinalPrompt | null;
  llm: RagLlmMeta | null;
  cost: RagCostEstimate | null;
  funnel: Record<string, number> | null;
  stageLatencies: Record<string, number> | null;
  warnings: string[] | null;
  truncated: boolean;
}

export interface ChatRequest {
  message: string;
  sessionToken: string | null;
  ragStrategy?: string;
  /** Spec 043 — request the full trace for the test-mode console. */
  debug?: boolean;
  /** Spec 043 — answer with no prior conversation history (clean comparison). */
  freshContext?: boolean;
  /** Spec 045 — test-mode only: guardrail block keys to omit from the system prompt. */
  disabledGuardrails?: string[];
  /** Spec 046 — test-mode only: force HyDE on (it is off by default). */
  enableHyde?: boolean;
  /** Spec 047 — test-mode: run the re-ranker on the default answer model (vs fast local). */
  rerankFull?: boolean;
  /** Spec 047 — test-mode: skip contextual compression (raw context → answer LLM). */
  disableCompression?: boolean;
}

export interface ChatResponse {
  message: string;
  sessionToken: string;
  messageId: number;
  quotaInfo: QuotaInfo;
  ragDebug?: RagDebugInfo | null;
  /** Spec 043 — present only when the request set debug (test mode). */
  ragTrace?: RagTrace | null;
}

export interface QuotaInfo {
  freeRemaining: number;
  freeLimit: number;
  usingCoins: boolean;
}

export interface ChatMessageDisplay {
  id: string;
  role: 'user' | 'assistant';
  content: string;
  timestamp: Date;
  status: 'sending' | 'delivered' | 'failed';
  ragDebug?: RagDebugInfo | null;
  /** Spec 043 — full pipeline trace, carried in test mode only. */
  ragTrace?: RagTrace | null;
  /** Spec 044 — live pipeline stage timings, filled in row-by-row while streaming. */
  stages?: StageEvent[];
}

export interface ChatAnalyticsResponse {
  totalSessions: number;
  totalMessages: number;
  sessionsThisMonth: number;
  messagesThisMonth: number;
}
