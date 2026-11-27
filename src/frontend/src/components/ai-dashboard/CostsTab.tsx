import { useMemo, type ReactNode } from 'react';
import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  CircularProgress,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Tooltip,
  Typography,
  useTheme,
} from '@mui/material';
import {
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
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { aiDashboardCostsApi, CostsDashboard } from '../../api/aiDashboardCostsApi';
import SectionHelp from './SectionHelp';
import CollapsibleAbout from './CollapsibleAbout';

/** Costs here are often sub-cent, so precision scales with magnitude (same rule as TelemetryPage). */
const fmtUsd = (n: number | null | undefined): string => {
  const v = n ?? 0;
  if (v === 0) return '$0';
  if (v < 0.01) return `$${v.toFixed(5)}`;
  if (v < 1) return `$${v.toFixed(4)}`;
  return `$${v.toLocaleString(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
};

const fmtNum = (n: number | null | undefined, digits = 0): string =>
  (n ?? 0).toLocaleString(undefined, { minimumFractionDigits: digits, maximumFractionDigits: digits });

const fmtMs = (n: number | null | undefined): string => {
  const v = n ?? 0;
  return v >= 1000 ? `${(v / 1000).toFixed(1)} s` : `${Math.round(v)} ms`;
};

function EstimatedChip() {
  const { t } = useTranslation('aiDashboardCosts');
  return (
    <Tooltip title={t('estimatedTooltip')}>
      <Chip
        label={t('estimatedChip')}
        size="small"
        color="warning"
        variant="outlined"
        sx={{ ml: 1, height: 20, fontSize: '0.7rem' }}
        data-testid="ai-dashboard-costs-estimated-chip"
      />
    </Tooltip>
  );
}

interface KpiProps {
  label: string;
  value: string;
  hint?: string;
  estimated?: boolean;
  testId: string;
  help?: string;
  helpKey?: string;
}

function Kpi({ label, value, hint, estimated, testId, help, helpKey }: KpiProps) {
  return (
    <Card variant="outlined" sx={{ height: '100%' }} data-testid={testId}>
      <CardContent>
        <Box sx={{ display: 'flex', alignItems: 'center' }}>
          <Typography variant="overline" color="text.secondary" sx={{ lineHeight: 1.3, display: 'block' }}>
            {label}
          </Typography>
          {help && <SectionHelp title={label} text={help} testId={`ai-dashboard-costs-help-kpi-${helpKey}`} />}
        </Box>
        <Box sx={{ display: 'flex', alignItems: 'center', flexWrap: 'wrap', mt: 0.5 }}>
          <Typography variant="h5" sx={{ fontWeight: 600 }}>
            {value}
          </Typography>
          {estimated && <EstimatedChip />}
        </Box>
        {hint && (
          <Typography variant="caption" color="text.secondary">
            {hint}
          </Typography>
        )}
      </CardContent>
    </Card>
  );
}

function SectionCard({
  title,
  subtitle,
  estimated,
  children,
  testId,
  help,
  helpKey,
}: {
  title: string;
  subtitle?: string;
  estimated?: boolean;
  children: ReactNode;
  testId?: string;
  help?: string;
  helpKey?: string;
}) {
  return (
    <Card variant="outlined" data-testid={testId}>
      <CardContent>
        <Box sx={{ display: 'flex', alignItems: 'center', flexWrap: 'wrap' }}>
          <Typography variant="h6">{title}</Typography>
          {help && <SectionHelp title={title} text={help} testId={`ai-dashboard-costs-help-${helpKey}`} />}
          {estimated && <EstimatedChip />}
        </Box>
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

function AboutCard({ data }: { data: CostsDashboard }) {
  const { t } = useTranslation('aiDashboardCosts');
  const list = (key: string) => t(key, { returnObjects: true }) as unknown as string[];
  const Bullets = ({ items }: { items: string[] }) => (
    <Box component="ul" sx={{ pl: 2.5, my: 0.5 }}>
      {(Array.isArray(items) ? items : []).map((s) => (
        <Typography component="li" variant="body2" key={s} sx={{ mb: 0.5 }}>
          {s}
        </Typography>
      ))}
    </Box>
  );
  const Heading = ({ children }: { children: ReactNode }) => (
    <Typography variant="subtitle2" sx={{ mt: 2 }}>
      {children}
    </Typography>
  );
  return (
    <CollapsibleAbout title={t('about.title')} testId="ai-dashboard-costs-about">
        <Heading>{t('about.sourceTitle')}</Heading>
        <Bullets items={list('about.source')} />
        <Heading>{t('about.howTitle')}</Heading>
        <Bullets items={list('about.how')} />
        <Heading>{t('about.frameworkTitle')}</Heading>
        <Typography variant="body2">{t('about.framework')}</Typography>
        <Heading>{t('about.whyTitle')}</Heading>
        <Bullets items={list('about.why')} />
        <Heading>{t('about.alternativesTitle')}</Heading>
        <Bullets items={list('about.alternatives')} />
        <Heading>{t('about.estimatedTitle')}</Heading>
        <Typography variant="body2">{t('about.measured')}</Typography>
        <Typography variant="body2" sx={{ mt: 1 }}>
          {t('about.estimatedIntro')}
        </Typography>
        <Bullets items={data.estimates} />
    </CollapsibleAbout>
  );
}

/** Spec 057 Lane A — Costs tab: totals, strategy, pipeline stage, model and daily breakdowns. */
export default function CostsTab({ days }: { days: number }) {
  const { t } = useTranslation('aiDashboardCosts');
  const theme = useTheme();
  const query = useQuery({
    queryKey: ['ai-dashboard', 'costs', days],
    queryFn: () => aiDashboardCostsApi.get(days),
  });
  const data = query.data;

  const anyEstimated = useMemo(() => (data?.byModel ?? []).some((m) => m.estimated), [data]);
  const stageName = (k: string) => t(`stage.names.${k}`, { defaultValue: k });
  const stageData = useMemo(
    () => (data?.byStage ?? []).map((s) => ({ ...s, label: stageName(s.stage) })),
    [data, t],
  );

  if (query.isLoading) {
    return (
      <Box data-testid="ai-dashboard-costs-panel" sx={{ display: 'flex', alignItems: 'center', gap: 2, py: 6, justifyContent: 'center' }}>
        <CircularProgress size={24} />
        <Typography color="text.secondary">{t('loading')}</Typography>
      </Box>
    );
  }

  if (query.isError || !data) {
    return (
      <Box data-testid="ai-dashboard-costs-panel">
        <Alert
          severity="error"
          data-testid="ai-dashboard-costs-error"
          action={
            <Button color="inherit" size="small" onClick={() => query.refetch()}>
              {t('retry')}
            </Button>
          }
        >
          {t('error')}
        </Alert>
      </Box>
    );
  }

  const tot = data.totals;
  const empty = tot.messages === 0 && data.byModel.length === 0 && data.byStrategy.length === 0;
  const primary = theme.palette.primary.main;
  const secondary = theme.palette.secondary.main;
  const axisColor = theme.palette.text.secondary;
  const gridColor = theme.palette.divider;
  const tooltipStyle = {
    backgroundColor: theme.palette.background.paper,
    border: `1px solid ${theme.palette.divider}`,
    color: theme.palette.text.primary,
  };

  return (
    <Box data-testid="ai-dashboard-costs-panel" sx={{ display: 'flex', flexDirection: 'column', gap: 2 }}>
      <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1, alignItems: 'center' }}>
        <Chip size="small" label={t(`scope.${data.scope}`)} data-testid="ai-dashboard-costs-scope" />
        <Typography variant="caption" color="text.secondary">
          {t('listPriceNote')}
        </Typography>
      </Box>

      {empty ? (
        <Alert severity="info" data-testid="ai-dashboard-costs-empty">
          {t('empty', { days: data.days })}
        </Alert>
      ) : (
        <>
          {/* KPI tiles */}
          <Box
            sx={{
              display: 'grid',
              gap: 2,
              gridTemplateColumns: { xs: 'repeat(2, minmax(0, 1fr))', sm: 'repeat(3, minmax(0, 1fr))', lg: 'repeat(6, minmax(0, 1fr))' },
            }}
          >
            <Kpi
              testId="ai-dashboard-costs-kpi-messages"
              helpKey="messages"
              help={t('help.kpis.messages')}
              label={t('kpi.messages')}
              value={fmtNum(tot.messages)}
              hint={t('kpi.conversationsHint', { count: tot.conversations })}
            />
            <Kpi
              testId="ai-dashboard-costs-kpi-total-cost"
              helpKey="totalCost"
              help={t('help.kpis.totalCost')}
              label={t('kpi.totalCost')}
              value={fmtUsd(tot.totalCostUsd)}
              estimated={anyEstimated}
            />
            <Kpi
              testId="ai-dashboard-costs-kpi-cost-per-conversation"
              helpKey="avgCostPerConversation"
              help={t('help.kpis.avgCostPerConversation')}
              label={t('kpi.avgCostPerConversation')}
              value={fmtUsd(tot.avgCostPerConversation)}
              estimated={anyEstimated}
            />
            <Kpi
              testId="ai-dashboard-costs-kpi-messages-per-conversation"
              helpKey="messagesPerConversation"
              help={t('help.kpis.messagesPerConversation')}
              label={t('kpi.messagesPerConversation')}
              value={fmtNum(tot.avgMessagesPerConversation, 1)}
              hint={t('kpi.latencyHint', { ms: fmtMs(tot.avgLatencyMs) })}
            />
            <Kpi
              testId="ai-dashboard-costs-kpi-input-tokens"
              helpKey="avgInputTokens"
              help={t('help.kpis.avgInputTokens')}
              label={t('kpi.avgInputTokens')}
              value={fmtNum(tot.avgInputTokens)}
              hint={t('kpi.perMessage')}
              estimated={anyEstimated}
            />
            <Kpi
              testId="ai-dashboard-costs-kpi-output-tokens"
              helpKey="avgOutputTokens"
              help={t('help.kpis.avgOutputTokens')}
              label={t('kpi.avgOutputTokens')}
              value={fmtNum(tot.avgOutputTokens)}
              hint={t('kpi.perMessage')}
              estimated={anyEstimated}
            />
          </Box>

          {/* By strategy */}
          <SectionCard
            testId="ai-dashboard-costs-strategy"
            helpKey="strategy"
            help={t('help.sections.strategy')}
            title={t('strategy.title')}
            subtitle={t('strategy.subtitle')}
            estimated={anyEstimated}
          >
            {data.byStrategy.length === 0 ? (
              <Typography variant="body2" color="text.secondary">{t('strategy.empty')}</Typography>
            ) : (
              <>
                <Box sx={{ display: 'grid', gap: 2, gridTemplateColumns: { xs: '1fr', md: '1fr 1fr' } }}>
                  <Box>
                    <Typography variant="subtitle2">{t('strategy.costChart')}</Typography>
                    <ResponsiveContainer width="100%" height={240}>
                      <BarChart data={data.byStrategy} margin={{ top: 8, right: 8, left: 0, bottom: 8 }}>
                        <CartesianGrid strokeDasharray="3 3" stroke={gridColor} vertical={false} />
                        <XAxis dataKey="strategy" tick={{ fontSize: 11, fill: axisColor }} interval={0} />
                        <YAxis tick={{ fontSize: 11, fill: axisColor }} tickFormatter={(v: number) => fmtUsd(v)} width={70} />
                        <ReTooltip contentStyle={tooltipStyle} formatter={(v: number) => fmtUsd(v)} />
                        <Bar dataKey="avgCostUsd" name={t('strategy.avgCost')} fill={primary} radius={[4, 4, 0, 0]} />
                      </BarChart>
                    </ResponsiveContainer>
                  </Box>
                  <Box>
                    <Typography variant="subtitle2">{t('strategy.latencyChart')}</Typography>
                    <ResponsiveContainer width="100%" height={240}>
                      <BarChart data={data.byStrategy} margin={{ top: 8, right: 8, left: 0, bottom: 8 }}>
                        <CartesianGrid strokeDasharray="3 3" stroke={gridColor} vertical={false} />
                        <XAxis dataKey="strategy" tick={{ fontSize: 11, fill: axisColor }} interval={0} />
                        <YAxis tick={{ fontSize: 11, fill: axisColor }} tickFormatter={(v: number) => fmtMs(v)} width={60} />
                        <ReTooltip contentStyle={tooltipStyle} formatter={(v: number) => fmtMs(v)} />
                        <Legend wrapperStyle={{ fontSize: 12 }} />
                        <Bar dataKey="avgTotalMs" name={t('strategy.avgMs')} fill={primary} radius={[4, 4, 0, 0]} />
                        <Bar dataKey="p90TotalMs" name={t('strategy.p90Ms')} fill={secondary} radius={[4, 4, 0, 0]} />
                      </BarChart>
                    </ResponsiveContainer>
                  </Box>
                </Box>
                <TableContainer sx={{ mt: 1 }}>
                  <Table size="small">
                    <TableHead>
                      <TableRow>
                        <TableCell />
                        <TableCell align="right">{t('strategy.turns')}</TableCell>
                        <TableCell align="right">{t('strategy.share')}</TableCell>
                        <TableCell align="right">{t('strategy.avgCost')}</TableCell>
                        <TableCell align="right">{t('strategy.avgMs')}</TableCell>
                        <TableCell align="right">{t('strategy.p90Ms')}</TableCell>
                      </TableRow>
                    </TableHead>
                    <TableBody>
                      {data.byStrategy.map((s) => (
                        <TableRow key={s.strategy} data-testid={`ai-dashboard-costs-strategy-row-${s.strategy}`}>
                          <TableCell>{s.strategy}</TableCell>
                          <TableCell align="right">{fmtNum(s.turns)}</TableCell>
                          <TableCell align="right">{fmtNum(s.sharePct, 1)}%</TableCell>
                          <TableCell align="right">{fmtUsd(s.avgCostUsd)}</TableCell>
                          <TableCell align="right">{fmtMs(s.avgTotalMs)}</TableCell>
                          <TableCell align="right">{fmtMs(s.p90TotalMs)}</TableCell>
                        </TableRow>
                      ))}
                    </TableBody>
                  </Table>
                </TableContainer>
              </>
            )}
          </SectionCard>

          {/* By pipeline stage */}
          <SectionCard
            testId="ai-dashboard-costs-stages"
            title={t('stage.title')}
            subtitle={t('stage.subtitle')}
            helpKey="stages"
            help={t('help.sections.stages')}
          >
            {stageData.length === 0 ? (
              <Typography variant="body2" color="text.secondary">{t('stage.empty')}</Typography>
            ) : (
              <>
                <ResponsiveContainer width="100%" height={Math.max(160, stageData.length * 44)}>
                  <BarChart data={stageData} layout="vertical" margin={{ top: 4, right: 24, left: 8, bottom: 4 }}>
                    <CartesianGrid strokeDasharray="3 3" stroke={gridColor} horizontal={false} />
                    <XAxis type="number" tick={{ fontSize: 11, fill: axisColor }} tickFormatter={(v: number) => fmtMs(v)} />
                    <YAxis type="category" dataKey="label" width={150} tick={{ fontSize: 11, fill: axisColor }} />
                    <ReTooltip
                      contentStyle={tooltipStyle}
                      formatter={(v: number, _n, item) => [
                        `${fmtMs(v)} · ${fmtNum((item?.payload as { sharePct?: number })?.sharePct, 1)}%`,
                        t('stage.avgMs'),
                      ]}
                    />
                    <Bar dataKey="avgMs" name={t('stage.avgMs')} fill={primary} radius={[0, 4, 4, 0]} />
                  </BarChart>
                </ResponsiveContainer>
                <TableContainer>
                  <Table size="small">
                    <TableHead>
                      <TableRow>
                        <TableCell />
                        <TableCell align="right">{t('stage.avgMs')}</TableCell>
                        <TableCell align="right">{t('stage.p50Ms')}</TableCell>
                        <TableCell align="right">{t('stage.p90Ms')}</TableCell>
                        <TableCell align="right">{t('stage.share')}</TableCell>
                      </TableRow>
                    </TableHead>
                    <TableBody>
                      {stageData.map((s) => (
                        <TableRow key={s.stage}>
                          <TableCell>{s.label}</TableCell>
                          <TableCell align="right">{fmtMs(s.avgMs)}</TableCell>
                          <TableCell align="right">{fmtMs(s.p50Ms)}</TableCell>
                          <TableCell align="right">{fmtMs(s.p90Ms)}</TableCell>
                          <TableCell align="right">{fmtNum(s.sharePct, 1)}%</TableCell>
                        </TableRow>
                      ))}
                    </TableBody>
                  </Table>
                </TableContainer>
                {stageData.every((s) => s.costUsd == null) && (
                  <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
                    {t('stage.noCost')}
                  </Typography>
                )}
              </>
            )}
          </SectionCard>

          {/* By model */}
          <SectionCard
            testId="ai-dashboard-costs-models"
            title={t('model.title')}
            helpKey="models"
            help={t('help.sections.models')}
          >
            {data.byModel.length === 0 ? (
              <Typography variant="body2" color="text.secondary">{t('model.empty')}</Typography>
            ) : (
              <TableContainer>
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>{t('model.provider')}</TableCell>
                      <TableCell>{t('model.model')}</TableCell>
                      <TableCell align="right">{t('model.calls')}</TableCell>
                      <TableCell align="right">{t('model.inputTokens')}</TableCell>
                      <TableCell align="right">{t('model.outputTokens')}</TableCell>
                      <TableCell align="right">{t('model.cost')}</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {data.byModel.map((m) => (
                      <TableRow key={`${m.provider}/${m.model}`} data-testid={`ai-dashboard-costs-model-row-${m.provider}`}>
                        <TableCell>{m.provider}</TableCell>
                        <TableCell sx={{ wordBreak: 'break-all' }}>{m.model}</TableCell>
                        <TableCell align="right">{fmtNum(m.calls)}</TableCell>
                        <TableCell align="right">{fmtNum(m.inputTokens)}</TableCell>
                        <TableCell align="right">{fmtNum(m.outputTokens)}</TableCell>
                        <TableCell align="right" sx={{ whiteSpace: 'nowrap' }}>
                          {fmtUsd(m.costUsd)}
                          {m.estimated && <EstimatedChip />}
                        </TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableContainer>
            )}
          </SectionCard>

          {/* Daily trend */}
          <SectionCard
            testId="ai-dashboard-costs-daily"
            title={t('daily.title')}
            estimated={anyEstimated}
            helpKey="daily"
            help={t('help.sections.daily')}
          >
            <ResponsiveContainer width="100%" height={220}>
              <LineChart data={data.daily} margin={{ top: 8, right: 8, left: 0, bottom: 8 }}>
                <CartesianGrid strokeDasharray="3 3" stroke={gridColor} vertical={false} />
                <XAxis dataKey="date" tick={{ fontSize: 11, fill: axisColor }} tickFormatter={(d: string) => d.slice(5)} minTickGap={16} />
                <YAxis yAxisId="msg" tick={{ fontSize: 11, fill: axisColor }} allowDecimals={false} width={40} />
                <YAxis yAxisId="usd" orientation="right" tick={{ fontSize: 11, fill: axisColor }} tickFormatter={(v: number) => fmtUsd(v)} width={70} />
                <ReTooltip
                  contentStyle={tooltipStyle}
                  formatter={(v: number, name: string) => (name === t('daily.cost') ? fmtUsd(v) : fmtNum(v))}
                />
                <Legend wrapperStyle={{ fontSize: 12 }} />
                <Line yAxisId="msg" type="monotone" dataKey="messages" name={t('daily.messages')} stroke={primary} strokeWidth={2} dot={false} />
                <Line yAxisId="usd" type="monotone" dataKey="costUsd" name={t('daily.cost')} stroke={secondary} strokeWidth={2} dot={false} />
              </LineChart>
            </ResponsiveContainer>
          </SectionCard>
        </>
      )}

      <AboutCard data={data} />
    </Box>
  );
}
