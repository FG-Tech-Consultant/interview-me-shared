/**
 * MCP Tool Catalog — frontend-side typed view.
 *
 * This file is the *frontend's* read-only view of the canonical tool list at
 * `mcp/tools.json` (single source of truth — see spec 032 REQ-DATA-1).
 *
 * Sync rule: when `mcp/tools.json` changes, mirror the change here. A future
 * build step may automate this; for now, the unit test in
 * `mcp-tools.test.ts` (see spec 032 task T053) asserts cardinality and shape.
 */
export type BillingTier = 'free' | 'coin-debited';

export interface McpTool {
  /** snake_case tool name (matches MCP server registration). */
  name: string;
  /** One-sentence description shown on the tool card. */
  description: string;
  /** Functional area the tool belongs to (candidates / jobs / matching / …). */
  scope: string;
  /** Free vs. coin-debited per Constitution Principle 9. */
  billingTier: BillingTier;
  /** Coin cost per invocation; 0 for free tools. */
  coinCost: number;
  /** Catalog roll-out phase (1 = ships first). */
  phase: 1 | 2 | 3;
  /** Whether the backend tool is live in production. False ⇒ "Coming soon" badge. */
  implemented: boolean;
  /** One-line type label for the response shape. */
  outputShape: string;
}

export const MCP_TOOLS: readonly McpTool[] = [
  {
    name: 'search_candidates',
    description:
      'Find candidates by role, seniority, location, skills. Returns masked profiles (no PII).',
    scope: 'candidates',
    billingTier: 'free',
    coinCost: 0,
    phase: 1,
    implemented: false,
    outputShape: 'MaskedCandidate[]',
  },
  {
    name: 'get_candidate',
    description:
      "Reveal a single candidate's full profile (email, LinkedIn, STAR stories, skills). Debits 1 CONTACT_REVEAL coin per call.",
    scope: 'candidates',
    billingTier: 'coin-debited',
    coinCost: 1,
    phase: 1,
    implemented: false,
    outputShape: 'FullCandidate',
  },
  {
    name: 'get_job',
    description:
      'Fetch a job posting by slug, including a fit-score breakdown if a candidate context is provided.',
    scope: 'jobs',
    billingTier: 'free',
    coinCost: 0,
    phase: 1,
    implemented: false,
    outputShape: 'JobWithFitBreakdown',
  },
  {
    name: 'score_candidate_for_job',
    description:
      'Compute a 0–100 fit score for a candidate against a job. Returns reasoning and a recommendation enum.',
    scope: 'matching',
    billingTier: 'coin-debited',
    coinCost: 1,
    phase: 1,
    implemented: false,
    outputShape: 'FitScore',
  },
  {
    name: 'list_open_jobs',
    description:
      'List currently published jobs across companies, filterable by company slug, location, or seniority.',
    scope: 'jobs',
    billingTier: 'free',
    coinCost: 0,
    phase: 1,
    implemented: false,
    outputShape: 'Job[]',
  },
  {
    name: 'interview_candidate',
    description:
      "Run a STAR-grounded chat round against a candidate's RAG-indexed stories. Returns a transcript + summary.",
    scope: 'candidates',
    billingTier: 'coin-debited',
    coinCost: 5,
    phase: 2,
    implemented: false,
    outputShape: 'InterviewTranscript',
  },
  {
    name: 'get_company',
    description:
      "Fetch a company's public profile by slug — sector, description, branding, open job count.",
    scope: 'companies',
    billingTier: 'free',
    coinCost: 0,
    phase: 2,
    implemented: false,
    outputShape: 'Company',
  },
  {
    name: 'get_skill_taxonomy',
    description:
      'Return the canonical skill list (id, name, category, aliases). Use to normalize skills before search.',
    scope: 'taxonomy',
    billingTier: 'free',
    coinCost: 0,
    phase: 2,
    implemented: false,
    outputShape: 'Skill[]',
  },
  {
    name: 'get_application_pipeline',
    description:
      'Read the application pipeline for a job — stages, candidate counts, recent activity.',
    scope: 'applications',
    billingTier: 'free',
    coinCost: 0,
    phase: 3,
    implemented: false,
    outputShape: 'Pipeline',
  },
  {
    name: 'submit_application',
    description:
      "Submit a candidate's application to a job posting on behalf of the agent's authenticated user.",
    scope: 'applications',
    billingTier: 'coin-debited',
    coinCost: 2,
    phase: 3,
    implemented: false,
    outputShape: 'ApplicationReceipt',
  },
] as const;
