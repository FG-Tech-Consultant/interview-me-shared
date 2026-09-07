import React, { useMemo, useState } from 'react';
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  CircularProgress,
  Dialog,
  DialogContent,
  DialogTitle,
  Divider,
  Grid,
  IconButton,
  MenuItem,
  Paper,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  TextField,
  ToggleButton,
  ToggleButtonGroup,
  Tooltip,
  Typography,
  useTheme,
} from '@mui/material';
import CloseIcon from '@mui/icons-material/Close';
import DownloadIcon from '@mui/icons-material/Download';
import InfoOutlinedIcon from '@mui/icons-material/InfoOutlined';
import PriceChangeIcon from '@mui/icons-material/PriceChange';
import RefreshIcon from '@mui/icons-material/Refresh';
import {
  Area,
  AreaChart,
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip as ReTooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import {
  BreakdownRow,
  ConversationRow,
  TelemetryScope,
  telemetryApi,
} from '../../api/telemetryApi';
import { useToast } from '../../hooks/useToast';

const PERIODS = [7, 30, 90, 365];

/** Compact token formatting — these numbers reach millions fast. */
const fmtTokens = (n: number | null | undefined): string => {
  const v = n ?? 0;
  if (v >= 1_000_000) return `${(v / 1_000_000).toFixed(2)}M`;
  if (v >= 1_000) return `${(v / 1_000).toFixed(1)}k`;
  return Math.round(v).toLocaleString();
};

/**
 * Costs here are frequently sub-cent (one question can cost $0.0004), so a fixed
 * 2-decimal format would render most of the dashboard as "$0.00". Scale the
 * precision to the magnitude instead.
 */
const fmtUsd = (n: number | null | undefined): string => {
  const v = n ?? 0;
  if (v === 0) return '$0';
  if (v < 0.01) return `$${v.toFixed(6)}`;
  if (v < 1) return `$${v.toFixed(4)}`;
  return `$${v.toLocaleString(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const fmtNum = (n: number | null | undefined, digits = 1): string =>
  (n ?? 0).toLocaleString(undefined, { minimumFractionDigits: digits, maximumFractionDigits: digits });

interface KpiProps {
  label: string;
  value: string;
  hint?: string;
  testId: string;
}

function Kpi({ label, value, hint, testId }: KpiProps) {
  return (
    <Card variant="outlined" sx={{ height: '100%' }} data-testid={testId}>
      <CardContent>
        <Typography variant="overline" color="text.secondary" sx={{ lineHeight: 1.3 }}>
          {label}
        </Typography>
        <Typography variant="h5" sx={{ fontWeight: 600, mt: 0.5 }}>
          {value}
        </Typography>
        {hint && (
          <Typography variant="caption" color="text.secondary">
            {hint}
          </Typography>
        )}
      </CardContent>
    </Card>
  );
}

/** One row of the "stat pair" list used by the distribution panel. */
function StatLine({ label, value }: { label: string; value: string }) {
  return (
    <Stack direction="row" justifyContent="space-between" sx={{ py: 0.5 }}>
      <Typography variant="body2" color="text.secondary">
        {label}
      </Typography>
      <Typography variant="body2" sx={{ fontWeight: 600 }}>
        {value}
      </Typography>
    </Stack>
  );
}

/**
 * Spec 049 — ADMIN-only LLM telemetry & cost analytics.
 *
 * Answers: what a whole conversation (interview) consumes and costs, how many
 * questions it has, what one question costs, and how that splits by request kind,
 * model, provider and day.
 *
 * Every cost is an ESTIMATE at configured list prices — production runs through a
 * subscription proxy whose real marginal cost is ~0. That caveat is rendered on the
 * page, not just documented here.
 */
const TelemetryPage: React.FC = () => {
  const { t } = useTranslation('admin');
  const theme = useTheme();
  const toast = useToast();
  const queryClient = useQueryClient();

  const [days, setDays] = useState(30);
  const [scope, setScope] = useState<TelemetryScope>('tenant');
  const [kind, setKind] = useState('');
  const [model, setModel] = useState('');
  const [detailId, setDetailId] = useState<number | null>(null);

  const filters = { days, scope, kind: kind || undefined, model: model || undefined };

  const overviewQuery = useQuery({
    queryKey: ['telemetry', 'overview', days, scope, kind, model],
    queryFn: () => telemetryApi.overview(filters),
  });

  const detailQuery = useQuery({
    queryKey: ['telemetry', 'conversation', detailId, scope],
    queryFn: () => telemetryApi.conversation(detailId as number, scope),
    enabled: detailId !== null,
  });

  const backfill = useMutation({
    mutationFn: telemetryApi.backfillCosts,
    onSuccess: (r) => {
      toast.success(
        t('telemetry.backfillDone', {
          defaultValue: 'Backfill complete: {{priced}} rows priced, {{unpriced}} still unpriced.',
          priced: r.priced,
          unpriced: r.stillUnpriced,
        }),
      );
      queryClient.invalidateQueries({ queryKey: ['telemetry'] });
    },
    onError: () =>
      toast.error(t('telemetry.backfillFailed', { defaultValue: 'Cost backfill failed.' })),
  });

  const data = overviewQuery.data;

  // Chart series. Recharts wants plain arrays; memoise so re-renders don't rebuild them.
  const dailySeries = useMemo(
    () =>
      (data?.daily ?? []).map((d) => ({
        date: d.date?.slice(5) ?? '',
        input: d.inputTokens,
        output: d.outputTokens,
        cost: Number(d.costUsd ?? 0),
        conversations: d.conversations,
      })),
    [data],
  );

  const kindSeries = useMemo(
    () =>
      (data?.byRequestKind ?? []).slice(0, 10).map((r) => ({
        key: r.key,
        cost: Number(r.costUsd ?? 0),
        tokens: r.totalTokens,
      })),
    [data],
  );

  const axisColor = theme.palette.text.secondary;
  const gridColor = theme.palette.divider;

  if (overviewQuery.isLoading) {
    return (
      <Box sx={{ display: 'flex', justifyContent: 'center', py: 8 }}>
        <CircularProgress />
      </Box>
    );
  }

  if (overviewQuery.isError || !data) {
    return (
      <Alert severity="error" data-testid="telemetry-error">
        {t('telemetry.loadError', { defaultValue: 'Could not load telemetry data.' })}
      </Alert>
    );
  }

  const { totals, conversations: conv } = data;

  const renderBreakdown = (rows: BreakdownRow[], testId: string, keyLabel: string) => (
    <TableContainer component={Paper} variant="outlined" data-testid={testId}>
      <Table size="small">
        <TableHead>
          <TableRow>
            <TableCell>{keyLabel}</TableCell>
            <TableCell align="right">{t('telemetry.calls', { defaultValue: 'Calls' })}</TableCell>
            <TableCell align="right">{t('telemetry.input', { defaultValue: 'Input' })}</TableCell>
            <TableCell align="right">{t('telemetry.output', { defaultValue: 'Output' })}</TableCell>
            <TableCell align="right">{t('telemetry.tokens', { defaultValue: 'Tokens' })}</TableCell>
            <TableCell align="right">{t('telemetry.estCost', { defaultValue: 'Est. cost' })}</TableCell>
            <TableCell align="right">{t('telemetry.avgLatency', { defaultValue: 'Avg latency' })}</TableCell>
          </TableRow>
        </TableHead>
        <TableBody>
          {rows.length === 0 && (
            <TableRow>
              <TableCell colSpan={7} align="center">
                <Typography variant="body2" color="text.secondary">
                  {t('telemetry.noData', { defaultValue: 'No data for this period.' })}
                </Typography>
              </TableCell>
            </TableRow>
          )}
          {rows.map((r) => (
            <TableRow key={r.key} hover>
              <TableCell>{r.key}</TableCell>
              <TableCell align="right">{r.events.toLocaleString()}</TableCell>
              <TableCell align="right">{fmtTokens(r.inputTokens)}</TableCell>
              <TableCell align="right">{fmtTokens(r.outputTokens)}</TableCell>
              <TableCell align="right">{fmtTokens(r.totalTokens)}</TableCell>
              <TableCell align="right">{fmtUsd(r.costUsd)}</TableCell>
              <TableCell align="right">{Math.round(r.avgLatencyMs).toLocaleString()} ms</TableCell>
            </TableRow>
          ))}
        </TableBody>
      </Table>
    </TableContainer>
  );

  const renderConversationRow = (r: ConversationRow) => (
    <TableRow
      key={r.sessionId}
      hover
      sx={{ cursor: 'pointer' }}
      onClick={() => setDetailId(r.sessionId)}
      data-testid={`telemetry-conversation-${r.sessionId}`}
    >
      <TableCell>#{r.sessionId}</TableCell>
      <TableCell>
        <Chip size="small" label={r.sessionKind ?? '—'} variant="outlined" />
      </TableCell>
      <TableCell align="right">{r.questions}</TableCell>
      <TableCell align="right">{r.events}</TableCell>
      <TableCell align="right">{fmtTokens(r.totalTokens)}</TableCell>
      <TableCell align="right">{fmtUsd(r.costUsd)}</TableCell>
      <TableCell align="right">
        {fmtUsd(r.questions > 0 ? r.costUsd / r.questions : 0)}
      </TableCell>
      <TableCell>{r.models ?? '—'}</TableCell>
    </TableRow>
  );

  return (
    <Box sx={{ p: { xs: 2, md: 3 } }} data-testid="telemetry-page">
      <Stack
        direction={{ xs: 'column', md: 'row' }}
        justifyContent="space-between"
        alignItems={{ xs: 'flex-start', md: 'center' }}
        spacing={2}
        sx={{ mb: 2 }}
      >
        <Box>
          <Typography variant="h4" sx={{ fontWeight: 600 }}>
            {t('telemetry.title', { defaultValue: 'LLM Telemetry & Cost' })}
          </Typography>
          <Typography variant="body2" color="text.secondary">
            {t('telemetry.subtitle', {
              defaultValue:
                'Token consumption and estimated cost per conversation, per question, and per model.',
            })}
          </Typography>
        </Box>
        <Stack direction="row" spacing={1}>
          <Button
            startIcon={<DownloadIcon />}
            variant="outlined"
            onClick={() => telemetryApi.downloadCsv(filters)}
            data-testid="telemetry-export-csv"
          >
            {t('telemetry.exportCsv', { defaultValue: 'Export CSV' })}
          </Button>
          <Tooltip title={t('telemetry.refresh', { defaultValue: 'Refresh' }) as string}>
            <IconButton onClick={() => overviewQuery.refetch()} data-testid="telemetry-refresh">
              <RefreshIcon />
            </IconButton>
          </Tooltip>
        </Stack>
      </Stack>

      {/* ---------------- Filters ---------------- */}
      <Paper variant="outlined" sx={{ p: 2, mb: 3 }}>
        <Stack direction={{ xs: 'column', md: 'row' }} spacing={2} alignItems={{ md: 'center' }}>
          <ToggleButtonGroup
            size="small"
            exclusive
            value={days}
            onChange={(_, v) => v && setDays(v)}
            data-testid="telemetry-period"
          >
            {PERIODS.map((p) => (
              <ToggleButton key={p} value={p} data-testid={`telemetry-period-${p}`}>
                {p}d
              </ToggleButton>
            ))}
          </ToggleButtonGroup>

          {data.platformScopeAvailable && (
            <ToggleButtonGroup
              size="small"
              exclusive
              value={scope}
              onChange={(_, v) => v && setScope(v)}
              data-testid="telemetry-scope"
            >
              <ToggleButton value="tenant">
                {t('telemetry.scopeTenant', { defaultValue: 'My tenant' })}
              </ToggleButton>
              <ToggleButton value="platform">
                {t('telemetry.scopePlatform', { defaultValue: 'Platform' })}
              </ToggleButton>
            </ToggleButtonGroup>
          )}

          <TextField
            select
            size="small"
            label={t('telemetry.filterKind', { defaultValue: 'Request kind' })}
            value={kind}
            onChange={(e) => setKind(e.target.value)}
            sx={{ minWidth: 200 }}
            data-testid="telemetry-filter-kind"
          >
            <MenuItem value="">{t('telemetry.all', { defaultValue: 'All' })}</MenuItem>
            {data.byRequestKind.map((r) => (
              <MenuItem key={r.key} value={r.key}>
                {r.key}
              </MenuItem>
            ))}
          </TextField>

          <TextField
            select
            size="small"
            label={t('telemetry.filterModel', { defaultValue: 'Model' })}
            value={model}
            onChange={(e) => setModel(e.target.value)}
            sx={{ minWidth: 200 }}
            data-testid="telemetry-filter-model"
          >
            <MenuItem value="">{t('telemetry.all', { defaultValue: 'All' })}</MenuItem>
            {data.byModel.map((r) => (
              <MenuItem key={r.key} value={r.key}>
                {r.key}
              </MenuItem>
            ))}
          </TextField>

          {data.platformScopeAvailable && (
            <Button
              size="small"
              startIcon={<PriceChangeIcon />}
              onClick={() => backfill.mutate()}
              disabled={backfill.isPending}
              data-testid="telemetry-backfill"
            >
              {t('telemetry.backfill', { defaultValue: 'Reprice history' })}
            </Button>
          )}
        </Stack>
      </Paper>

      {/* ---------------- Disclaimers ---------------- */}
      <Alert severity="info" icon={<InfoOutlinedIcon />} sx={{ mb: 2 }} data-testid="telemetry-estimate-note">
        {t('telemetry.estimateDisclaimer', {
          defaultValue:
            'Costs are ESTIMATES at configured provider list prices. Production runs through a subscription proxy, so real marginal cost differs.',
        })}
      </Alert>

      {totals.unpricedEvents > 0 && (
        <Alert severity="warning" sx={{ mb: 2 }} data-testid="telemetry-unpriced-warning">
          {t('telemetry.unpricedWarning', {
            defaultValue:
              '{{count}} call(s) used a model with no price entry and counted as $0 — the totals below understate real cost.',
            count: totals.unpricedEvents,
          })}
        </Alert>
      )}

      {/* ---------------- KPIs ---------------- */}
      <Grid container spacing={2} sx={{ mb: 3 }}>
        <Grid item xs={12} sm={6} md={3}>
          <Kpi
            testId="kpi-total-cost"
            label={t('telemetry.kpiTotalCost', { defaultValue: 'Estimated cost' })}
            value={fmtUsd(totals.estCostUsd)}
            hint={t('telemetry.kpiOverEvents', {
              defaultValue: '{{count}} LLM calls',
              count: totals.events,
            })}
          />
        </Grid>
        <Grid item xs={12} sm={6} md={3}>
          <Kpi
            testId="kpi-conversations"
            label={t('telemetry.kpiConversations', { defaultValue: 'Conversations' })}
            value={totals.conversations.toLocaleString()}
            hint={t('telemetry.kpiAvgQuestions', {
              defaultValue: '{{n}} questions on average',
              n: fmtNum(conv.avgQuestions),
            })}
          />
        </Grid>
        <Grid item xs={12} sm={6} md={3}>
          <Kpi
            testId="kpi-cost-per-conversation"
            label={t('telemetry.kpiCostPerConversation', { defaultValue: 'Cost / conversation' })}
            value={fmtUsd(conv.avgCostUsd)}
            hint={t('telemetry.kpiMedian', {
              defaultValue: 'median {{v}}',
              v: fmtUsd(conv.medianCostUsd),
            })}
          />
        </Grid>
        <Grid item xs={12} sm={6} md={3}>
          <Kpi
            testId="kpi-cost-per-question"
            label={t('telemetry.kpiCostPerQuestion', { defaultValue: 'Cost / question' })}
            value={fmtUsd(conv.avgCostPerQuestion)}
            hint={t('telemetry.kpiTokensPerQuestion', {
              defaultValue: '{{v}} tokens/question',
              v: fmtTokens(conv.avgTokensPerQuestion),
            })}
          />
        </Grid>

        <Grid item xs={12} sm={6} md={3}>
          <Kpi
            testId="kpi-total-tokens"
            label={t('telemetry.kpiTotalTokens', { defaultValue: 'Total tokens' })}
            value={fmtTokens(totals.totalTokens)}
            hint={`${fmtTokens(totals.inputTokens)} in / ${fmtTokens(totals.outputTokens)} out`}
          />
        </Grid>
        <Grid item xs={12} sm={6} md={3}>
          <Kpi
            testId="kpi-tokens-per-conversation"
            label={t('telemetry.kpiTokensPerConversation', { defaultValue: 'Tokens / conversation' })}
            value={fmtTokens(conv.avgTokens)}
            hint={t('telemetry.kpiMedianP95', {
              defaultValue: 'median {{m}} · p95 {{p}}',
              m: fmtTokens(conv.medianTokens),
              p: fmtTokens(conv.p95Tokens),
            })}
          />
        </Grid>
        <Grid item xs={12} sm={6} md={3}>
          <Kpi
            testId="kpi-avg-latency"
            label={t('telemetry.kpiAvgLatency', { defaultValue: 'Avg latency' })}
            value={`${Math.round(totals.avgLatencyMs).toLocaleString()} ms`}
            hint={t('telemetry.kpiPerCall', { defaultValue: 'per LLM call' })}
          />
        </Grid>
        <Grid item xs={12} sm={6} md={3}>
          <Kpi
            testId="kpi-calls-per-question"
            label={t('telemetry.kpiCallsPerConversation', { defaultValue: 'LLM calls / conversation' })}
            value={fmtNum(conv.avgEventsPerConversation)}
            hint={t('telemetry.kpiCallsHint', {
              defaultValue: 'includes RAG side-calls',
            })}
          />
        </Grid>
      </Grid>

      {/* ---------------- Charts ---------------- */}
      <Grid container spacing={2} sx={{ mb: 3 }}>
        <Grid item xs={12} md={7}>
          <Paper variant="outlined" sx={{ p: 2, height: 320 }}>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>
              {t('telemetry.chartTokens', { defaultValue: 'Daily tokens (input vs output)' })}
            </Typography>
            <ResponsiveContainer width="100%" height="88%">
              <AreaChart data={dailySeries}>
                <CartesianGrid strokeDasharray="3 3" stroke={gridColor} />
                <XAxis dataKey="date" stroke={axisColor} fontSize={12} />
                <YAxis stroke={axisColor} fontSize={12} tickFormatter={fmtTokens} />
                <ReTooltip
                  formatter={(v: number) => fmtTokens(v)}
                  contentStyle={{
                    background: theme.palette.background.paper,
                    border: `1px solid ${gridColor}`,
                  }}
                />
                <Legend />
                <Area
                  type="monotone"
                  dataKey="input"
                  stackId="1"
                  stroke={theme.palette.primary.main}
                  fill={theme.palette.primary.light}
                  name={t('telemetry.input', { defaultValue: 'Input' }) as string}
                />
                <Area
                  type="monotone"
                  dataKey="output"
                  stackId="1"
                  stroke={theme.palette.secondary.main}
                  fill={theme.palette.secondary.light}
                  name={t('telemetry.output', { defaultValue: 'Output' }) as string}
                />
              </AreaChart>
            </ResponsiveContainer>
          </Paper>
        </Grid>

        <Grid item xs={12} md={5}>
          <Paper variant="outlined" sx={{ p: 2, height: 320 }}>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>
              {t('telemetry.chartCost', { defaultValue: 'Daily estimated cost (USD)' })}
            </Typography>
            <ResponsiveContainer width="100%" height="88%">
              <LineChart data={dailySeries}>
                <CartesianGrid strokeDasharray="3 3" stroke={gridColor} />
                <XAxis dataKey="date" stroke={axisColor} fontSize={12} />
                <YAxis stroke={axisColor} fontSize={12} tickFormatter={(v) => fmtUsd(v)} />
                <ReTooltip
                  formatter={(v: number) => fmtUsd(v)}
                  contentStyle={{
                    background: theme.palette.background.paper,
                    border: `1px solid ${gridColor}`,
                  }}
                />
                <Line
                  type="monotone"
                  dataKey="cost"
                  stroke={theme.palette.error.main}
                  dot={false}
                  name={t('telemetry.estCost', { defaultValue: 'Est. cost' }) as string}
                />
              </LineChart>
            </ResponsiveContainer>
          </Paper>
        </Grid>

        <Grid item xs={12}>
          <Paper variant="outlined" sx={{ p: 2, height: 300 }}>
            <Typography variant="subtitle2" sx={{ mb: 1 }}>
              {t('telemetry.chartByKind', { defaultValue: 'Estimated cost by request kind' })}
            </Typography>
            <ResponsiveContainer width="100%" height="86%">
              <BarChart data={kindSeries} layout="vertical" margin={{ left: 60 }}>
                <CartesianGrid strokeDasharray="3 3" stroke={gridColor} />
                <XAxis type="number" stroke={axisColor} fontSize={12} tickFormatter={(v) => fmtUsd(v)} />
                <YAxis type="category" dataKey="key" stroke={axisColor} fontSize={11} width={150} />
                <ReTooltip
                  formatter={(v: number) => fmtUsd(v)}
                  contentStyle={{
                    background: theme.palette.background.paper,
                    border: `1px solid ${gridColor}`,
                  }}
                />
                <Bar
                  dataKey="cost"
                  fill={theme.palette.primary.main}
                  name={t('telemetry.estCost', { defaultValue: 'Est. cost' }) as string}
                />
              </BarChart>
            </ResponsiveContainer>
          </Paper>
        </Grid>
      </Grid>

      {/* ---------------- Distribution + extremes ---------------- */}
      <Grid container spacing={2} sx={{ mb: 3 }}>
        <Grid item xs={12} md={6}>
          <Paper variant="outlined" sx={{ p: 2 }} data-testid="telemetry-distribution">
            <Typography variant="subtitle2" sx={{ mb: 1 }}>
              {t('telemetry.distribution', { defaultValue: 'Per-conversation distribution' })}
            </Typography>
            <StatLine
              label={t('telemetry.avgTokens', { defaultValue: 'Average tokens' })}
              value={fmtTokens(conv.avgTokens)}
            />
            <StatLine
              label={t('telemetry.medianTokens', { defaultValue: 'Median tokens' })}
              value={fmtTokens(conv.medianTokens)}
            />
            <StatLine
              label={t('telemetry.p95Tokens', { defaultValue: 'p95 tokens' })}
              value={fmtTokens(conv.p95Tokens)}
            />
            <StatLine
              label={t('telemetry.minMaxTokens', { defaultValue: 'Min / max tokens' })}
              value={`${fmtTokens(conv.minTokens)} / ${fmtTokens(conv.maxTokens)}`}
            />
            <Divider sx={{ my: 1 }} />
            <StatLine
              label={t('telemetry.avgCost', { defaultValue: 'Average cost' })}
              value={fmtUsd(conv.avgCostUsd)}
            />
            <StatLine
              label={t('telemetry.medianCost', { defaultValue: 'Median cost' })}
              value={fmtUsd(conv.medianCostUsd)}
            />
            <StatLine
              label={t('telemetry.p95Cost', { defaultValue: 'p95 cost' })}
              value={fmtUsd(conv.p95CostUsd)}
            />
            <StatLine
              label={t('telemetry.minMaxCost', { defaultValue: 'Min / max cost' })}
              value={`${fmtUsd(conv.minCostUsd)} / ${fmtUsd(conv.maxCostUsd)}`}
            />
            <Divider sx={{ my: 1 }} />
            <StatLine
              label={t('telemetry.avgQuestions', { defaultValue: 'Questions per conversation' })}
              value={`${fmtNum(conv.avgQuestions)} (max ${conv.maxQuestions})`}
            />
            <StatLine
              label={t('telemetry.tokensPerQuestion', { defaultValue: 'Tokens per question' })}
              value={`${fmtTokens(conv.avgTokensPerQuestion)} (${fmtTokens(
                conv.avgInputTokensPerQuestion,
              )} in / ${fmtTokens(conv.avgOutputTokensPerQuestion)} out)`}
            />
            <StatLine
              label={t('telemetry.costPerQuestion', { defaultValue: 'Cost per question' })}
              value={fmtUsd(conv.avgCostPerQuestion)}
            />
          </Paper>
        </Grid>

        <Grid item xs={12} md={6}>
          <Stack spacing={2}>
            {[
              {
                row: data.mostExpensiveConversation,
                title: t('telemetry.mostExpensive', { defaultValue: 'Most expensive conversation' }),
                testId: 'telemetry-most-expensive',
              },
              {
                row: data.cheapestConversation,
                title: t('telemetry.cheapest', { defaultValue: 'Cheapest conversation' }),
                testId: 'telemetry-cheapest',
              },
            ].map(({ row, title, testId }) => (
              <Paper
                key={testId}
                variant="outlined"
                sx={{ p: 2, cursor: row ? 'pointer' : 'default' }}
                onClick={() => row && setDetailId(row.sessionId)}
                data-testid={testId}
              >
                <Typography variant="subtitle2" sx={{ mb: 1 }}>
                  {title}
                </Typography>
                {!row ? (
                  <Typography variant="body2" color="text.secondary">
                    {t('telemetry.noData', { defaultValue: 'No data for this period.' })}
                  </Typography>
                ) : (
                  <>
                    <Typography variant="h5" sx={{ fontWeight: 600 }}>
                      {fmtUsd(row.costUsd)}
                    </Typography>
                    <Typography variant="body2" color="text.secondary">
                      {t('telemetry.extremeHint', {
                        defaultValue:
                          'session #{{id}} · {{q}} questions · {{tokens}} tokens · {{perQ}}/question',
                        id: row.sessionId,
                        q: row.questions,
                        tokens: fmtTokens(row.totalTokens),
                        perQ: fmtUsd(row.questions > 0 ? row.costUsd / row.questions : 0),
                      })}
                    </Typography>
                    <Chip size="small" sx={{ mt: 1 }} label={row.models ?? '—'} variant="outlined" />
                  </>
                )}
              </Paper>
            ))}
          </Stack>
        </Grid>
      </Grid>

      {/* ---------------- Breakdown tables ---------------- */}
      <Typography variant="h6" sx={{ mb: 1 }}>
        {t('telemetry.byModel', { defaultValue: 'By model' })}
      </Typography>
      <Box sx={{ mb: 3 }}>
        {renderBreakdown(data.byModel, 'telemetry-by-model', t('telemetry.model', { defaultValue: 'Model' }))}
      </Box>

      <Typography variant="h6" sx={{ mb: 1 }}>
        {t('telemetry.byKind', { defaultValue: 'By request kind' })}
      </Typography>
      <Box sx={{ mb: 3 }}>
        {renderBreakdown(
          data.byRequestKind,
          'telemetry-by-kind',
          t('telemetry.kind', { defaultValue: 'Request kind' }),
        )}
      </Box>

      <Typography variant="h6" sx={{ mb: 1 }}>
        {t('telemetry.byProvider', { defaultValue: 'By provider & source' })}
      </Typography>
      <Grid container spacing={2} sx={{ mb: 3 }}>
        <Grid item xs={12} md={6}>
          {renderBreakdown(
            data.byProvider,
            'telemetry-by-provider',
            t('telemetry.provider', { defaultValue: 'Provider' }),
          )}
        </Grid>
        <Grid item xs={12} md={6}>
          {renderBreakdown(
            data.bySource,
            'telemetry-by-source',
            t('telemetry.source', { defaultValue: 'Source' }),
          )}
        </Grid>
      </Grid>

      {/* ---------------- Top conversations ---------------- */}
      <Typography variant="h6" sx={{ mb: 1 }}>
        {t('telemetry.topConversations', { defaultValue: 'Most expensive conversations' })}
      </Typography>
      <TableContainer component={Paper} variant="outlined" data-testid="telemetry-conversations">
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>{t('telemetry.session', { defaultValue: 'Session' })}</TableCell>
              <TableCell>{t('telemetry.sessionKind', { defaultValue: 'Kind' })}</TableCell>
              <TableCell align="right">{t('telemetry.questions', { defaultValue: 'Questions' })}</TableCell>
              <TableCell align="right">{t('telemetry.calls', { defaultValue: 'Calls' })}</TableCell>
              <TableCell align="right">{t('telemetry.tokens', { defaultValue: 'Tokens' })}</TableCell>
              <TableCell align="right">{t('telemetry.estCost', { defaultValue: 'Est. cost' })}</TableCell>
              <TableCell align="right">
                {t('telemetry.costPerQuestionShort', { defaultValue: '$/question' })}
              </TableCell>
              <TableCell>{t('telemetry.models', { defaultValue: 'Models' })}</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {data.topConversations.length === 0 && (
              <TableRow>
                <TableCell colSpan={8} align="center">
                  <Typography variant="body2" color="text.secondary">
                    {t('telemetry.noConversations', {
                      defaultValue:
                        'No conversations recorded yet in this period. Conversation-level data is collected from v1.89.0 onwards.',
                    })}
                  </Typography>
                </TableCell>
              </TableRow>
            )}
            {data.topConversations.map(renderConversationRow)}
          </TableBody>
        </Table>
      </TableContainer>

      {/* ---------------- Drill-down ---------------- */}
      <Dialog
        open={detailId !== null}
        onClose={() => setDetailId(null)}
        maxWidth="lg"
        fullWidth
        data-testid="telemetry-detail-dialog"
      >
        <DialogTitle>
          <Stack direction="row" justifyContent="space-between" alignItems="center">
            <span>
              {t('telemetry.conversationDetail', { defaultValue: 'Conversation' })} #{detailId}
            </span>
            <IconButton onClick={() => setDetailId(null)} size="small">
              <CloseIcon />
            </IconButton>
          </Stack>
        </DialogTitle>
        <DialogContent dividers>
          {detailQuery.isLoading && <CircularProgress size={24} />}
          {detailQuery.data && (
            <>
              <Stack direction="row" spacing={3} sx={{ mb: 2, flexWrap: 'wrap' }}>
                <Box>
                  <Typography variant="overline" color="text.secondary">
                    {t('telemetry.estCost', { defaultValue: 'Est. cost' })}
                  </Typography>
                  <Typography variant="h6">{fmtUsd(detailQuery.data.summary.costUsd)}</Typography>
                </Box>
                <Box>
                  <Typography variant="overline" color="text.secondary">
                    {t('telemetry.questions', { defaultValue: 'Questions' })}
                  </Typography>
                  <Typography variant="h6">{detailQuery.data.summary.questions}</Typography>
                </Box>
                <Box>
                  <Typography variant="overline" color="text.secondary">
                    {t('telemetry.tokens', { defaultValue: 'Tokens' })}
                  </Typography>
                  <Typography variant="h6">
                    {fmtTokens(detailQuery.data.summary.totalTokens)}
                  </Typography>
                </Box>
                <Box>
                  <Typography variant="overline" color="text.secondary">
                    {t('telemetry.calls', { defaultValue: 'Calls' })}
                  </Typography>
                  <Typography variant="h6">{detailQuery.data.summary.events}</Typography>
                </Box>
              </Stack>

              <TableContainer component={Paper} variant="outlined">
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>{t('telemetry.turn', { defaultValue: 'Q#' })}</TableCell>
                      <TableCell>{t('telemetry.kind', { defaultValue: 'Request kind' })}</TableCell>
                      <TableCell>{t('telemetry.model', { defaultValue: 'Model' })}</TableCell>
                      <TableCell align="right">{t('telemetry.input', { defaultValue: 'Input' })}</TableCell>
                      <TableCell align="right">{t('telemetry.output', { defaultValue: 'Output' })}</TableCell>
                      <TableCell align="right">{t('telemetry.estCost', { defaultValue: 'Est. cost' })}</TableCell>
                      <TableCell align="right">{t('telemetry.latency', { defaultValue: 'Latency' })}</TableCell>
                      <TableCell>{t('telemetry.when', { defaultValue: 'When' })}</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {detailQuery.data.events.map((e) => (
                      <TableRow key={e.id} hover>
                        <TableCell>{e.turnIndex ?? '—'}</TableCell>
                        <TableCell>{e.requestKind}</TableCell>
                        <TableCell>
                          {e.model}
                          {!e.priced && (
                            <Chip
                              size="small"
                              color="warning"
                              variant="outlined"
                              sx={{ ml: 1 }}
                              label={t('telemetry.unpriced', { defaultValue: 'unpriced' })}
                            />
                          )}
                        </TableCell>
                        <TableCell align="right">{e.inputTokens.toLocaleString()}</TableCell>
                        <TableCell align="right">{e.outputTokens.toLocaleString()}</TableCell>
                        <TableCell align="right">{fmtUsd(e.costUsd)}</TableCell>
                        <TableCell align="right">
                          {e.latencyMs === null ? '—' : `${e.latencyMs.toLocaleString()} ms`}
                        </TableCell>
                        <TableCell>{new Date(e.createdAt).toLocaleString()}</TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableContainer>
            </>
          )}
        </DialogContent>
      </Dialog>
    </Box>
  );
};

export default TelemetryPage;
