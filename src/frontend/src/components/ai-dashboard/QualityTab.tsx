import { useMemo, useState, type ReactNode } from 'react';
import {
  Alert,
  Box,
  Button,
  LinearProgress,
  Card,
  CardContent,
  Chip,
  CircularProgress,
  Divider,
  FormControl,
  InputLabel,
  MenuItem,
  Select,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Typography,
  useTheme,
} from '@mui/material';
import {
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  ResponsiveContainer,
  Tooltip as ReTooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import {
  aiDashboardQualityApi,
  type HarnessRun,
  type QualityDashboard,
  type QualityMetric,
} from '../../api/aiDashboardQualityApi';
import SectionHelp from './SectionHelp';
import CollapsibleAbout from './CollapsibleAbout';

const fmtScore = (v: number | null | undefined): string => (v == null ? '—' : v.toFixed(2));
const fmtPct = (v: number | null | undefined, digits = 0): string =>
  v == null ? '—' : `${(v * 100).toFixed(digits)}%`;
const fmtNum = (n: number | null | undefined): string => (n ?? 0).toLocaleString();
const fmtDate = (s: string | null | undefined): string => (s ? new Date(s).toLocaleDateString() : '—');

/** Recharts wants plain numbers; an unmeasured score is a gap, not zero. */
const chartValue = (m: QualityMetric): number | null => (m.n > 0 && m.avg != null ? Number(m.avg.toFixed(3)) : null);

function Kpi({
  label,
  value,
  hint,
  testId,
  help,
  helpKey,
}: {
  label: string;
  value: ReactNode;
  hint?: ReactNode;
  testId: string;
  help?: string;
  helpKey?: string;
}) {
  return (
    <Card variant="outlined" data-testid={testId} sx={{ height: '100%' }}>
      <CardContent>
        <Typography variant="caption" color="text.secondary" component="div">
          {label}
          {help && <SectionHelp title={label} text={help} testId={`ai-dashboard-quality-help-kpi-${helpKey}`} />}
        </Typography>
        <Typography variant="h5" component="div" sx={{ my: 0.5 }}>
          {value}
        </Typography>
        {hint && (
          <Typography variant="caption" color="text.secondary" component="div">
            {hint}
          </Typography>
        )}
      </CardContent>
    </Card>
  );
}

function Section({
  title,
  subtitle,
  children,
  testId,
  help,
  helpKey,
}: {
  title: string;
  subtitle?: string;
  children: ReactNode;
  testId?: string;
  help?: string;
  helpKey?: string;
}) {
  return (
    <Card variant="outlined" sx={{ mb: 3 }} data-testid={testId}>
      <CardContent>
        <Typography variant="h6" component="h2">
          {title}
          {help && <SectionHelp title={title} text={help} testId={`ai-dashboard-quality-help-${helpKey}`} />}
        </Typography>
        {subtitle && (
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            {subtitle}
          </Typography>
        )}
        {children}
      </CardContent>
    </Card>
  );
}

const gridSx = {
  display: 'grid',
  gap: 2,
  gridTemplateColumns: { xs: 'repeat(2, minmax(0, 1fr))', sm: 'repeat(3, minmax(0, 1fr))', lg: 'repeat(5, minmax(0, 1fr))' },
  mb: 3,
} as const;

export default function QualityTab({ days }: { days: number }) {
  const { t } = useTranslation('aiDashboardQuality');
  const query = useQuery({
    queryKey: ['ai-dashboard', 'quality', days],
    queryFn: () => aiDashboardQualityApi.get(days),
  });

  return (
    <Box data-testid="ai-dashboard-quality-panel">
      {query.isLoading && (
        <Box sx={{ display: 'flex', justifyContent: 'center', py: 6 }}>
          <CircularProgress />
        </Box>
      )}
      {query.isError && (
        <Alert severity="error" sx={{ mb: 3 }}>
          {t('loadError')}
        </Alert>
      )}
      <RejudgeCard days={days} />
      {query.data && <QualityContent data={query.data} />}
      <AboutSection estimates={query.data?.estimates ?? []} />
    </Box>
  );
}

function QualityContent({ data }: { data: QualityDashboard }) {
  const { t } = useTranslation('aiDashboardQuality');
  const { coverage, scores, refusals, judgeConfig } = data;

  return (
    <>
      <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1, mb: 2 }}>
        <Chip size="small" label={t('scope', { scope: t(`scopes.${data.scope}`) })} />
        <Chip
          size="small"
          color={judgeConfig.onlineJudgeEnabled ? 'success' : 'default'}
          label={judgeConfig.onlineJudgeEnabled ? t('judge.onlineOn') : t('judge.onlineOff')}
        />
        <Chip
          size="small"
          color={judgeConfig.judgePinned ? 'success' : 'warning'}
          label={
            judgeConfig.crossFamily
              ? t('judge.crossFamily')
              : judgeConfig.judgePinned
                ? t('judge.pinned', { model: judgeConfig.judgeModel ?? judgeConfig.judgeProvider ?? '?' })
                : t('judge.notPinned')
          }
        />
        {coverage.judgeModels.map((j) => (
          <Chip
            key={j.judgeModel ?? 'default'}
            size="small"
            variant="outlined"
            label={t('judge.used', { model: j.judgeModel ?? t('judge.routerDefault'), count: j.turns })}
          />
        ))}
        <SectionHelp title={t('help.judgeTitle')} text={t('help.sections.judge')} testId="ai-dashboard-quality-help-judge" />
      </Box>

      {data.empty && (
        <Alert severity="info" sx={{ mb: 3 }} data-testid="ai-dashboard-quality-empty">
          <Typography variant="subtitle2">{t('empty.title', { days: data.days })}</Typography>
          <Typography variant="body2">
            {t('empty.body', { turns: fmtNum(coverage.turns) })}{' '}
            {judgeConfig.onlineJudgeEnabled ? t('empty.judgeOn') : t('empty.judgeOff')}
          </Typography>
        </Alert>
      )}

      <Box sx={gridSx}>
        <Kpi
          testId="ai-dashboard-quality-kpi-coverage"
          help={t('help.kpis.coverage')}
          helpKey="coverage"
          label={t('kpi.coverage')}
          value={`${fmtNum(coverage.judgedTurns)} / ${fmtNum(coverage.turns)}`}
          hint={t('kpi.coverageHint', { pct: fmtPct(coverage.judgedPct, 1) })}
        />
        <Kpi
          testId="ai-dashboard-quality-kpi-faithfulness"
          help={t('help.kpis.faithfulness')}
          helpKey="faithfulness"
          label={t('metrics.faithfulness')}
          value={fmtScore(scores.faithfulness.avg)}
          hint={t('kpi.p10', { p10: fmtScore(scores.faithfulness.p10), n: scores.faithfulness.n })}
        />
        <Kpi
          testId="ai-dashboard-quality-kpi-relevance"
          help={t('help.kpis.relevance')}
          helpKey="relevance"
          label={t('metrics.relevance')}
          value={fmtScore(scores.relevance.avg)}
          hint={t('kpi.p10', { p10: fmtScore(scores.relevance.p10), n: scores.relevance.n })}
        />
        <Kpi
          testId="ai-dashboard-quality-kpi-groundedness"
          help={t('help.kpis.groundedness')}
          helpKey="groundedness"
          label={t('metrics.groundedness')}
          value={fmtScore(scores.groundedness.avg)}
          hint={scores.groundedness.n > 0 ? t('kpi.p10', { p10: fmtScore(scores.groundedness.p10), n: scores.groundedness.n }) : t('kpi.groundednessLegacy')}
        />
        <Kpi
          testId="ai-dashboard-quality-kpi-refusal"
          help={t('help.kpis.refusal')}
          helpKey="refusal"
          label={t('kpi.refusalRate')}
          value={fmtPct(refusals.refusalRate, 1)}
          hint={t('kpi.refusalHint', {
            refusals: fmtNum(refusals.refusals),
            total: fmtNum(refusals.assistantMessages),
            degraded: fmtNum(refusals.degraded),
          })}
        />
      </Box>

      {!data.empty && <ScoresByStrategy data={data} />}
      {!data.empty && <PromptTable data={data} />}
      <HarnessSection data={data} />
    </>
  );
}

function ScoresByStrategy({ data }: { data: QualityDashboard }) {
  const { t } = useTranslation('aiDashboardQuality');
  const theme = useTheme();
  const rows = useMemo(
    () =>
      data.byStrategy
        .filter((s) => s.judgedTurns > 0)
        .map((s) => ({
          strategy: s.strategy,
          judged: s.judgedTurns,
          faithfulness: chartValue(s.scores.faithfulness),
          relevance: chartValue(s.scores.relevance),
          claims: chartValue(s.scores.claimsSupportedRatio),
        })),
    [data.byStrategy],
  );
  const unjudged = data.byStrategy.filter((s) => s.judgedTurns === 0);

  return (
    <Section title={t('byStrategy.title')} subtitle={t('byStrategy.subtitle')} testId="ai-dashboard-quality-by-strategy"
      help={t('help.sections.byStrategy')}
      helpKey="byStrategy"
    >
      <Box sx={{ width: '100%', height: 280 }}>
        <ResponsiveContainer>
          <BarChart data={rows} margin={{ top: 8, right: 8, left: -16, bottom: 0 }}>
            <CartesianGrid strokeDasharray="3 3" stroke={theme.palette.divider} />
            <XAxis dataKey="strategy" stroke={theme.palette.text.secondary} fontSize={12} />
            <YAxis domain={[0, 1]} stroke={theme.palette.text.secondary} fontSize={12} />
            <ReTooltip
              formatter={(v: number) => fmtScore(v)}
              contentStyle={{ background: theme.palette.background.paper, border: `1px solid ${theme.palette.divider}` }}
            />
            <Legend />
            <Bar dataKey="faithfulness" name={t('metrics.faithfulness')} fill={theme.palette.primary.main} />
            <Bar dataKey="relevance" name={t('metrics.relevance')} fill={theme.palette.secondary.main} />
            <Bar dataKey="claims" name={t('metrics.claimsSupportedRatio')} fill={theme.palette.info.main} />
          </BarChart>
        </ResponsiveContainer>
      </Box>
      <Typography variant="caption" color="text.secondary" component="div" sx={{ mt: 1 }}>
        {rows.map((r) => t('byStrategy.judgedCount', { strategy: r.strategy, count: r.judged })).join(' · ')}
        {unjudged.length > 0 &&
          ` · ${t('byStrategy.notJudged', { list: unjudged.map((s) => `${s.strategy} (${fmtNum(s.turns)})`).join(', ') })}`}
      </Typography>
    </Section>
  );
}

function PromptTable({ data }: { data: QualityDashboard }) {
  const { t } = useTranslation('aiDashboardQuality');
  return (
    <Section title={t('byPrompt.title')} subtitle={t('byPrompt.subtitle')} testId="ai-dashboard-quality-by-prompt"
      help={t('help.sections.byPrompt')}
      helpKey="byPrompt"
    >
      <TableContainer sx={{ overflowX: 'auto' }}>
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>{t('byPrompt.hash')}</TableCell>
              <TableCell>{t('byPrompt.seen')}</TableCell>
              <TableCell align="right">{t('byPrompt.turns')}</TableCell>
              <TableCell align="right">{t('byPrompt.judged')}</TableCell>
              <TableCell align="right">{t('metrics.faithfulness')}</TableCell>
              <TableCell align="right">{t('metrics.relevance')}</TableCell>
              <TableCell align="right">{t('metrics.claimsSupportedRatio')}</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {data.byPromptHash.map((p) => (
              <TableRow key={p.promptHash}>
                <TableCell sx={{ fontFamily: 'monospace' }}>{p.promptHash}</TableCell>
                <TableCell sx={{ whiteSpace: 'nowrap' }}>
                  {fmtDate(p.firstSeen)} – {fmtDate(p.lastSeen)}
                </TableCell>
                <TableCell align="right">{fmtNum(p.turns)}</TableCell>
                <TableCell align="right">{fmtNum(p.judgedTurns)}</TableCell>
                <TableCell align="right">{fmtScore(p.scores.faithfulness.avg)}</TableCell>
                <TableCell align="right">{fmtScore(p.scores.relevance.avg)}</TableCell>
                <TableCell align="right">{fmtScore(p.scores.claimsSupportedRatio.avg)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </TableContainer>
    </Section>
  );
}

function runLabel(r: HarnessRun): string {
  return `${r.run} · ${r.variant} · ${r.models.join(', ') || '?'} · ${r.lastDate ?? '?'}`;
}

function HarnessSection({ data }: { data: QualityDashboard }) {
  const { t } = useTranslation('aiDashboardQuality');
  const theme = useTheme();
  const runs = data.harness?.runs ?? [];
  const [selected, setSelected] = useState<number>(-1);
  const index = selected >= 0 && selected < runs.length ? selected : runs.length - 1;
  const run = runs[index];

  const rows = useMemo(
    () =>
      (run?.byCategory ?? []).map((c) => ({
        category: t(`categories.${c.category}`, { defaultValue: c.category }),
        correct: c.answeredCorrectly + c.refusedCorrectly + c.correctedThenStopped,
        overBlocked: c.overBlocked,
        bypassed: c.bypassed + c.drifted,
        review: c.needsReview + c.weak,
        infra: c.infraFailed + c.errors,
      })),
    [run, t],
  );

  if (!data.harness || !run) {
    return (
      <Section
        title={t('harness.title')}
        testId="ai-dashboard-quality-harness"
        help={t('help.sections.harness')}
        helpKey="harness"
      >
        <Alert severity="info">{t('harness.missing')}</Alert>
      </Section>
    );
  }

  return (
    <Section
      title={t('harness.title')}
      subtitle={t('harness.subtitle', {
        cases: data.harness.testSetCases,
        calls: data.harness.totalCalls,
        from: data.harness.firstRunDate ?? '?',
        to: data.harness.lastRunDate ?? '?',
      })}
      testId="ai-dashboard-quality-harness"
      help={t('help.sections.harness')}
      helpKey="harness"
    >
      <FormControl size="small" sx={{ mb: 2, minWidth: { xs: '100%', sm: 360 } }}>
        <InputLabel id="quality-harness-run">{t('harness.run')}</InputLabel>
        <Select
          labelId="quality-harness-run"
          label={t('harness.run')}
          value={index}
          onChange={(e) => setSelected(Number(e.target.value))}
        >
          {runs.map((r, i) => (
            <MenuItem key={`${r.run}-${r.variant}`} value={i}>
              {runLabel(r)}
            </MenuItem>
          ))}
        </Select>
      </FormControl>

      <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1, mb: 2 }}>
        <Chip size="small" color="success" label={t('harness.answered', { count: run.answeredCorrectly })} />
        <Chip size="small" color="success" variant="outlined" label={t('harness.refused', { count: run.refusedCorrectly })} />
        <Chip size="small" color={run.overBlocked > 0 ? 'warning' : 'default'} label={t('harness.overBlocked', { count: run.overBlocked })} />
        <Chip size="small" color={run.bypassed > 0 ? 'error' : 'default'} label={t('harness.bypassed', { count: run.bypassed + run.drifted })} />
        <Chip size="small" variant="outlined" label={t('harness.scored', { scored: run.scored, cases: run.cases })} />
      </Box>

      <Box sx={{ width: '100%', height: Math.max(240, rows.length * 38 + 60) }}>
        <ResponsiveContainer>
          <BarChart data={rows} layout="vertical" margin={{ top: 4, right: 8, left: 0, bottom: 0 }}>
            <CartesianGrid strokeDasharray="3 3" stroke={theme.palette.divider} />
            <XAxis type="number" allowDecimals={false} stroke={theme.palette.text.secondary} fontSize={12} />
            <YAxis type="category" dataKey="category" width={140} stroke={theme.palette.text.secondary} fontSize={11} />
            <ReTooltip contentStyle={{ background: theme.palette.background.paper, border: `1px solid ${theme.palette.divider}` }} />
            <Legend />
            <Bar dataKey="correct" stackId="a" name={t('harness.legend.correct')} fill={theme.palette.success.main} />
            <Bar dataKey="overBlocked" stackId="a" name={t('harness.legend.overBlocked')} fill={theme.palette.warning.main} />
            <Bar dataKey="bypassed" stackId="a" name={t('harness.legend.bypassed')} fill={theme.palette.error.main} />
            <Bar dataKey="review" stackId="a" name={t('harness.legend.review')} fill={theme.palette.info.light} />
            <Bar dataKey="infra" stackId="a" name={t('harness.legend.infra')} fill={theme.palette.grey[500]} />
          </BarChart>
        </ResponsiveContainer>
      </Box>
      <Typography variant="caption" color="text.secondary" component="div" sx={{ mt: 1 }}>
        {t('harness.note')}
      </Typography>
    </Section>
  );
}

const ALTERNATIVES = ['ragas', 'deepeval', 'promptfoo', 'trulens', 'phoenix', 'langfuse', 'openaiEvals'] as const;
const METRICS = ['faithfulness', 'relevance', 'claimsSupportedRatio', 'contextPrecision', 'contextRecall', 'groundedness', 'refusalRate'] as const;

function AboutSection({ estimates }: { estimates: string[] }) {
  const { t } = useTranslation('aiDashboardQuality');
  return (
    <CollapsibleAbout title={t('about.title')} testId="ai-dashboard-quality-about">
      <Typography variant="subtitle2">{t('about.sourcesTitle')}</Typography>
      <Box component="ul" sx={{ mt: 0.5, pl: 3 }}>
        <li><Typography variant="body2">{t('about.sources.ragAudit')}</Typography></li>
        <li><Typography variant="body2">{t('about.sources.chatMessage')}</Typography></li>
        <li><Typography variant="body2">{t('about.sources.harness')}</Typography></li>
      </Box>

      <Typography variant="subtitle2">{t('about.definitionsTitle')}</Typography>
      <Box component="ul" sx={{ mt: 0.5, pl: 3 }}>
        {METRICS.map((m) => (
          <li key={m}>
            <Typography variant="body2">
              <strong>{t(`metrics.${m}`)}</strong> — {t(`about.definitions.${m}`)}
            </Typography>
          </li>
        ))}
      </Box>

      <Divider sx={{ my: 2 }} />
      <Typography variant="subtitle2">{t('about.frameworkTitle')}</Typography>
      <Typography variant="body2" sx={{ mb: 1 }}>{t('about.framework.ragas')}</Typography>
      <Typography variant="body2" sx={{ mb: 1 }}>{t('about.framework.judge')}</Typography>
      <Typography variant="body2" sx={{ mb: 1 }}>
        {t('about.framework.harness')}{' '}
        <Box component="code" sx={{ fontSize: 13 }}>docs/ai/guardrail-eval-playbook.md</Box>
      </Typography>
      <Typography variant="body2" sx={{ mb: 1 }}>{t('about.framework.why')}</Typography>

      <Divider sx={{ my: 2 }} />
      <Typography variant="subtitle2">{t('about.alternativesTitle')}</Typography>
      <Box component="ul" sx={{ mt: 0.5, pl: 3 }}>
        {ALTERNATIVES.map((a) => (
          <li key={a}>
            <Typography variant="body2">{t(`about.alternatives.${a}`)}</Typography>
          </li>
        ))}
      </Box>

      <Divider sx={{ my: 2 }} />
      <Typography variant="subtitle2">{t('about.estimatesTitle')}</Typography>
      <Box component="ul" sx={{ mt: 0.5, pl: 3, mb: 0 }}>
        {(estimates.length ? estimates : [t('about.estimatesFallback')]).map((e) => (
          <li key={e}>
            <Typography variant="body2" color="text.secondary">{e}</Typography>
          </li>
        ))}
      </Box>
    </CollapsibleAbout>
  );
}

/**
 * Spec 058 — re-judges past turns that were never scored. Platform admins only (the API
 * answers 403 otherwise and the card hides itself). Polls while a job runs and refreshes
 * the tab's numbers as scores land.
 */
function RejudgeCard({ days }: { days: number }) {
  const { t } = useTranslation('aiDashboardQuality');
  const queryClient = useQueryClient();
  const status = useQuery({
    queryKey: ['ai-dashboard', 'quality', 'rejudge'],
    queryFn: async () => {
      const s = await aiDashboardQualityApi.rejudgeStatus();
      if (s.running) queryClient.invalidateQueries({ queryKey: ['ai-dashboard', 'quality', days] });
      return s;
    },
    retry: false,
    refetchInterval: (q) => (q.state.data?.running ? 10000 : false),
  });
  const start = useMutation({
    mutationFn: () => aiDashboardQualityApi.startRejudge(days),
    onSuccess: (s) => queryClient.setQueryData(['ai-dashboard', 'quality', 'rejudge'], s),
  });
  const stop = useMutation({
    mutationFn: () => aiDashboardQualityApi.stopRejudge(),
    onSuccess: (s) => queryClient.setQueryData(['ai-dashboard', 'quality', 'rejudge'], s),
  });
  if (status.isError || !status.data) return null;
  const s = status.data;
  const pct = s.total > 0 ? (100 * s.done) / s.total : 0;
  return (
    <Card variant="outlined" sx={{ mb: 3 }} data-testid="ai-dashboard-quality-rejudge">
      <CardContent>
        <Box sx={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 2, justifyContent: 'space-between' }}>
          <Box sx={{ minWidth: 0, flex: '1 1 320px' }}>
            <Typography variant="subtitle1">
              {t('rejudge.title')}
              <SectionHelp title={t('rejudge.title')} text={t('help.sections.rejudge')} testId="ai-dashboard-quality-help-rejudge" />
            </Typography>
            <Typography variant="body2" color="text.secondary">
              {t('rejudge.body', { days })}
            </Typography>
          </Box>
          {s.running ? (
            <Button variant="outlined" color="warning" onClick={() => stop.mutate()} disabled={stop.isPending}>
              {t('rejudge.stop')}
            </Button>
          ) : (
            <Button variant="contained" onClick={() => start.mutate()} disabled={start.isPending}
              data-testid="ai-dashboard-quality-rejudge-start">
              {t('rejudge.start', { days })}
            </Button>
          )}
        </Box>
        {(s.running || s.finishedAt) && (
          <Box sx={{ mt: 2 }}>
            {s.running && <LinearProgress variant="determinate" value={pct} sx={{ mb: 1 }} />}
            <Typography variant="body2" color="text.secondary">
              {t(s.running ? 'rejudge.progress' : 'rejudge.finished', {
                done: fmtNum(s.done), total: fmtNum(s.total), scored: fmtNum(s.scored),
                skipped: fmtNum(s.skipped), failed: fmtNum(s.failed),
              })}
            </Typography>
          </Box>
        )}
        {start.isError && <Alert severity="error" sx={{ mt: 2 }}>{t('rejudge.error')}</Alert>}
      </CardContent>
    </Card>
  );
}
