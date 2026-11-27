import React from 'react';
import { useTranslation } from 'react-i18next';
import {
  Accordion,
  AccordionDetails,
  AccordionSummary,
  Box,
  Chip,
  Divider,
  Stack,
  Typography,
} from '@mui/material';
import ExpandMoreIcon from '@mui/icons-material/ExpandMore';
import type { GuardVerdictValue, RagDocRef, RagTrace } from '../../types/chat';

interface Props {
  trace: RagTrace;
}

const mono = { fontFamily: 'monospace', fontSize: '0.7rem' } as const;

/** One collapsible section; renders nothing when it has no data unless `always`. */
const TraceSection: React.FC<{
  id: string;
  title: string;
  count?: number;
  children: React.ReactNode;
}> = ({ id, title, count, children }) => (
  <Accordion disableGutters elevation={0} square data-testid={`rag-trace-section-${id}`}
    sx={{ '&:before': { display: 'none' }, borderBottom: '1px solid', borderColor: 'divider' }}>
    <AccordionSummary expandIcon={<ExpandMoreIcon fontSize="small" />} sx={{ minHeight: 36, px: 1 }}>
      <Typography variant="caption" sx={{ fontWeight: 600 }}>
        {title}{count != null ? ` (${count})` : ''}
      </Typography>
    </AccordionSummary>
    <AccordionDetails sx={{ px: 1, pt: 0, pb: 1 }}>{children}</AccordionDetails>
  </Accordion>
);

const DocList: React.FC<{ docs: RagDocRef[] | null | undefined; showScores?: boolean; emptyLabel: string }> = ({
  docs,
  showScores,
  emptyLabel,
}) => {
  if (!docs || docs.length === 0) {
    return <Typography variant="caption" color="text.secondary">{emptyLabel}</Typography>;
  }
  return (
    <Stack spacing={0.5}>
      {docs.map((d, i) => (
        <Box key={i} sx={{ borderLeft: '2px solid', borderColor: 'divider', pl: 1 }}>
          <Box sx={{ display: 'flex', gap: 0.5, flexWrap: 'wrap', alignItems: 'center' }}>
            <Chip size="small" label={d.type} sx={{ height: 16, fontSize: '0.6rem' }} />
            {showScores && d.bm25Rank != null && (
              <Typography component="span" sx={mono}>bm25#{d.bm25Rank}</Typography>
            )}
            {showScores && d.vectorRank != null && (
              <Typography component="span" sx={mono}>vec#{d.vectorRank}</Typography>
            )}
            {showScores && d.rrfScore != null && (
              <Typography component="span" sx={mono}>rrf={d.rrfScore.toFixed(4)}</Typography>
            )}
          </Box>
          <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>
            {d.snippet}
          </Typography>
        </Box>
      ))}
    </Stack>
  );
};

/** Spec 057 — chip colour per guard verdict. */
const verdictColor = (v: GuardVerdictValue): 'success' | 'warning' | 'error' | 'default' =>
  v === 'allow' ? 'success' : v === 'flag' ? 'warning' : v === 'block' ? 'error' : 'default';

const fmtUsd = (v: number | null | undefined): string =>
  v == null ? '—' : `$${v < 0.01 ? v.toFixed(6) : v.toFixed(4)}`;

export const ChatTraceConsole: React.FC<Props> = ({ trace }) => {
  const { t } = useTranslation('chat');
  const tr = (k: string, d: string) => t(`trace.${k}`, { defaultValue: d });
  const empty = tr('empty', 'No data for this stage.');
  const fp = trace.finalPrompt;
  const bd = fp?.breakdown;
  const cost = trace.cost;

  return (
    <Box data-testid="rag-trace-console" sx={{ mt: 0.5, border: '1px solid', borderColor: 'divider', borderRadius: 1, bgcolor: 'action.hover' }}>
      <Box sx={{ px: 1, py: 0.5, display: 'flex', gap: 0.5, flexWrap: 'wrap', alignItems: 'center' }}>
        <Typography variant="caption" sx={{ fontWeight: 700 }}>{tr('title', 'RAG trace')}</Typography>
        {trace.ref && (
          <Chip size="small" variant="outlined" label={`#${trace.ref}`} sx={{ ...mono, height: 18 }} />
        )}
        <Chip size="small" color="primary" label={trace.strategy} sx={{ height: 18, fontSize: '0.62rem' }} />
        {trace.resolvedPath && trace.resolvedPath !== trace.strategy && (
          <Chip size="small" variant="outlined" label={`→ ${trace.resolvedPath}`} sx={{ height: 18, fontSize: '0.62rem' }} />
        )}
        {trace.fallbackUsed && (
          <Chip size="small" color="warning" label={tr('fallback', 'fallback')} sx={{ height: 18, fontSize: '0.62rem' }} />
        )}
        {trace.truncated && (
          <Chip size="small" variant="outlined" label={tr('truncated', 'truncated')} sx={{ height: 18, fontSize: '0.62rem' }} />
        )}
        {(trace.warnings ?? []).map((w) => (
          <Chip key={w} size="small" color="default" variant="outlined" label={w} sx={{ height: 18, fontSize: '0.62rem' }} />
        ))}
      </Box>
      <Divider />

      {/* Spec 057/059 — Jev guard verdicts (test mode, only when the guard ran): input, then output. */}
      {(['jev', 'jevOutput'] as const).map((key) => {
        const g = trace.guard?.[key];
        if (!g) return null;
        const signals = Object.entries(g.signals ?? {}).sort((a, b) => b[1] - a[1]);
        return (
          <React.Fragment key={key}>
            <Box
              data-testid={key === 'jev' ? 'rag-trace-guard-jev' : 'rag-trace-guard-jev-output'}
              sx={{ px: 1, py: 0.5, display: 'flex', gap: 1, flexWrap: 'wrap', alignItems: 'center' }}
            >
              <Typography variant="caption" sx={{ fontWeight: 700 }}>
                {key === 'jev' ? tr('guard.jev', 'Jev guard') : tr('guard.jevOutput', 'Jev output guard')}
              </Typography>
              <Chip
                size="small"
                color={verdictColor(g.verdict)}
                label={tr(`guard.verdicts.${g.verdict}`, g.verdict)}
                sx={{ height: 18, fontSize: '0.62rem' }}
              />
              <Typography variant="caption" sx={mono}>
                {tr('guard.score', 'score')}={g.score == null ? '—' : g.score.toFixed(3)}
              </Typography>
              {g.label && <Typography variant="caption" sx={mono}>{g.label}</Typography>}
              <Typography variant="caption" sx={mono}>{g.latencyMs ?? 0}ms</Typography>
              {g.model && <Typography variant="caption" color="text.secondary" sx={mono}>{g.model}</Typography>}
              <Chip
                size="small"
                variant={g.enforced ? 'filled' : 'outlined'}
                color={g.enforced ? 'error' : 'default'}
                label={g.enforced ? tr('guard.enforced', 'enforced (answer replaced)') : tr('guard.notEnforced', 'not enforced')}
                sx={{ height: 18, fontSize: '0.62rem' }}
              />
              {g.reason && (
                <Typography variant="caption" color="text.secondary" sx={mono}>({g.reason})</Typography>
              )}
            </Box>
            {signals.length > 0 && (
              <Box sx={{ px: 1, pb: 0.5, display: 'flex', gap: 1, flexWrap: 'wrap' }}
                data-testid={key === 'jev' ? 'rag-trace-guard-jev-signals' : 'rag-trace-guard-jev-output-signals'}>
                <Typography variant="caption" color="text.secondary">{tr('guard.signals', 'questions')}:</Typography>
                {signals.map(([q, p]) => (
                  <Typography key={q} variant="caption"
                    sx={{ ...mono, fontWeight: p >= 0.7 ? 700 : 400, color: p >= 0.7 ? 'error.main' : p >= 0.35 ? 'warning.main' : 'text.secondary' }}>
                    {q}={p.toFixed(2)}
                  </Typography>
                ))}
                {(g.reasons ?? []).length > 0 && (
                  <Typography variant="caption" color="text.secondary" sx={mono}>→ {(g.reasons ?? []).join(', ')}</Typography>
                )}
              </Box>
            )}
            <Divider />
          </React.Fragment>
        );
      })}

      <TraceSection id="multiquery" title={tr('sections.multiQuery', 'Multi-query')} count={trace.multiQueryVariants?.length}>
        {trace.multiQueryVariants && trace.multiQueryVariants.length > 0 ? (
          <Stack spacing={0.25}>
            {trace.multiQueryVariants.map((q, i) => (
              <Typography key={i} variant="caption" sx={mono}>• {q}</Typography>
            ))}
          </Stack>
        ) : <Typography variant="caption" color="text.secondary">{empty}</Typography>}
      </TraceSection>

      <TraceSection id="hyde" title={tr('sections.hyde', 'HyDE')}>
        {trace.hydeUsed ? (
          <Typography variant="caption" color="text.secondary" sx={{ whiteSpace: 'pre-wrap' }}>{trace.hydeText}</Typography>
        ) : <Typography variant="caption" color="text.secondary">{tr('hydeNotUsed', 'Not used for this strategy.')}</Typography>}
      </TraceSection>

      {/* Counts come from the funnel (TRUE totals). The doc lists below are capped
          at 40 items for the UI (see the "truncated" chip), so the list length is
          NOT the real count — the funnel is. */}
      <TraceSection id="vector" title={tr('sections.vector', 'Vector (semantic) results')} count={trace.funnel?.vectorHits ?? trace.vectorResults?.length}>
        <DocList docs={trace.vectorResults} showScores emptyLabel={empty} />
      </TraceSection>

      <TraceSection id="lexical" title={tr('sections.lexical', 'Lexical (BM25) results')} count={trace.funnel?.lexicalHits ?? trace.lexicalResults?.length}>
        <DocList docs={trace.lexicalResults} showScores emptyLabel={empty} />
      </TraceSection>

      <TraceSection id="prererank" title={tr('sections.preRerank', 'Candidates (pre-rerank, deduped by source)')} count={trace.funnel?.fusedCandidates ?? trace.preRerank?.length}>
        <DocList docs={trace.preRerank} showScores emptyLabel={empty} />
      </TraceSection>

      <TraceSection id="postrerank" title={tr('sections.postRerank', 'After re-rank')} count={trace.funnel?.reranked ?? trace.postRerank?.length}>
        <DocList docs={trace.postRerank} emptyLabel={empty} />
      </TraceSection>

      <TraceSection id="graph" title={tr('sections.graph', 'Graph insights')}>
        {trace.graph ? (
          <Stack spacing={0.25}>
            <Typography variant="caption" sx={mono}>skills: {trace.graph.mentionedSkills.join(', ') || '—'}</Typography>
            <Typography variant="caption" sx={mono}>related: {trace.graph.relatedSkills.join(', ') || '—'}</Typography>
            <Typography variant="caption" sx={mono}>domains: {trace.graph.domains.join(', ') || '—'}</Typography>
          </Stack>
        ) : <Typography variant="caption" color="text.secondary">{empty}</Typography>}
      </TraceSection>

      <TraceSection id="compression" title={tr('sections.compression', 'Compression')}>
        {trace.compression ? (
          <Stack spacing={0.5}>
            <Typography variant="caption" sx={mono}>
              {trace.compression.beforeChars} → {trace.compression.afterChars} chars
            </Typography>
            {/* INPUT to the compression LLM (the raw retrieved context) shown first. */}
            {trace.compression.beforeText != null && (
              <Box>
                <Typography variant="caption" sx={{ fontWeight: 600 }}>{tr('compressionBefore', 'Input → compression LLM (raw retrieved context)')}</Typography>
                <Box component="pre" sx={{ ...mono, whiteSpace: 'pre-wrap', mt: 0.25, maxHeight: 180, overflow: 'auto', m: 0 }}>
                  {trace.compression.beforeText}
                </Box>
              </Box>
            )}
            {/* OUTPUT of the compression LLM → this becomes the answer LLM's context. */}
            {trace.compression.afterText != null && (
              <Box>
                <Typography variant="caption" sx={{ fontWeight: 600 }}>{tr('compressionAfter', 'Output ← compression LLM (→ sent as context to the answer LLM)')}</Typography>
                <Box component="pre" sx={{ ...mono, whiteSpace: 'pre-wrap', mt: 0.25, maxHeight: 180, overflow: 'auto', m: 0 }}>
                  {trace.compression.afterText}
                </Box>
              </Box>
            )}
          </Stack>
        ) : <Typography variant="caption" color="text.secondary">{empty}</Typography>}
      </TraceSection>

      <TraceSection id="history" title={tr('sections.history', 'Conversation history sent')} count={trace.history?.length}>
        {trace.history && trace.history.length > 0 ? (
          <Stack spacing={0.5}>
            {trace.history.map((m, i) => (
              <Typography key={i} variant="caption" sx={{ ...mono, whiteSpace: 'pre-wrap' }}>
                [{m.role}] {m.content}
              </Typography>
            ))}
          </Stack>
        ) : <Typography variant="caption" color="text.secondary">{empty}</Typography>}
      </TraceSection>

      <TraceSection id="finalprompt" title={tr('sections.finalPrompt', 'Final request sent to LLM')}>
        {fp ? (
          <Box data-testid="rag-trace-final-prompt">
            <Typography variant="caption" sx={{ fontWeight: 600 }}>
              {fp.chars} chars · {fp.tokens} tokens
            </Typography>
            {bd && (
              <Typography variant="caption" color="text.secondary" sx={{ display: 'block' }}>
                {`${tr('breakdown', 'est. tokens')}: system ${bd.system ?? 0} · context ${bd.context ?? 0} · history ${bd.history ?? 0} · user ${bd.user ?? 0}`}
              </Typography>
            )}
            {/* The REAL request shape: one system block + the message array
                (history already ends with the current user question). Rendered
                together so the console never hides what actually went out. */}
            <Typography variant="caption" sx={{ fontWeight: 600, display: 'block', mt: 0.5 }}>[system]</Typography>
            <Box component="pre" sx={{ ...mono, whiteSpace: 'pre-wrap', mt: 0.25, maxHeight: 260, overflow: 'auto', m: 0 }}>
              {fp.text}
            </Box>
            {(trace.history ?? []).map((m, i) => (
              <Box key={i}>
                <Typography variant="caption" sx={{ fontWeight: 600, display: 'block', mt: 0.5 }}>[{m.role}]</Typography>
                <Box component="pre" sx={{ ...mono, whiteSpace: 'pre-wrap', mt: 0.25, maxHeight: 120, overflow: 'auto', m: 0 }}>
                  {m.content}
                </Box>
              </Box>
            ))}
          </Box>
        ) : <Typography variant="caption" color="text.secondary">{empty}</Typography>}
      </TraceSection>

      <TraceSection id="llm" title={tr('sections.llm', 'LLM response')}>
        {trace.llm ? (
          <Stack spacing={0.25}>
            <Typography variant="caption" sx={mono}>
              {trace.llm.provider}/{trace.llm.model} · {trace.llm.latencyMs}ms
            </Typography>
            <Typography variant="caption" color="text.secondary" sx={{ whiteSpace: 'pre-wrap' }}>{trace.llm.answer}</Typography>
          </Stack>
        ) : <Typography variant="caption" color="text.secondary">{empty}</Typography>}
      </TraceSection>

      <Box sx={{ px: 1, py: 0.75, display: 'flex', gap: 2, flexWrap: 'wrap' }} data-testid="rag-trace-tokens">
        <Typography variant="caption" sx={mono}>
          {tr('tokens', 'tokens')}: in {(trace.llm?.inputEstimated ? trace.llm?.estInputTokens : trace.llm?.inputTokens) ?? '—'}
          {trace.llm?.inputEstimated ? ` ${tr('estimated', '(est; provider reported ' + (trace.llm?.inputTokens ?? '—') + ')')}` : ''}
          {' '}· out {trace.llm?.outputTokens ?? '—'} · total {(trace.llm?.inputEstimated ? (Number(trace.llm?.estInputTokens ?? 0) + Number(trace.llm?.outputTokens ?? 0)) : trace.llm?.totalTokens) ?? '—'}
        </Typography>
        <Typography variant="caption" sx={mono} data-testid="rag-trace-cost">
          {tr('cost', 'est. cost')}: {cost?.unpriced ? tr('unpriced', 'n/a (unpriced)') : `${fmtUsd(cost?.inputUsd)} + ${fmtUsd(cost?.outputUsd)} = ${fmtUsd(cost?.totalUsd)}`}
        </Typography>
      </Box>
      <Typography variant="caption" color="text.secondary" sx={{ px: 1, pb: 0.5, display: 'block', fontSize: '0.6rem' }}>
        {tr('costCaveat', 'Estimate at public list prices; production proxy marginal cost differs.')}
      </Typography>
    </Box>
  );
};
