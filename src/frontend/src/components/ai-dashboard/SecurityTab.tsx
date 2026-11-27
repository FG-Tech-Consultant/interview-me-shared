import {
  Alert,
  Box,
  Card,
  CardContent,
  Chip,
  CircularProgress,
  Divider,
  Grid,
  Paper,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Typography,
  useTheme,
} from '@mui/material';
import type { ChipProps } from '@mui/material';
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
import type { ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import SectionHelp from './SectionHelp';
import CollapsibleAbout from './CollapsibleAbout';
import JevAbSection from './JevAbSection';
import {
  aiDashboardSecurityApi,
  LayerStatus,
  SecurityDashboard,
  SecurityLayer,
} from '../../api/aiDashboardSecurityApi';

/**
 * Spec 057 Lane C — Security tab: what protects the profile chatbot, what attacks look like in
 * numbers, the framework we follow and the market alternatives. Counts and categories only.
 */

const OWASP = ['LLM01', 'LLM02', 'LLM03', 'LLM04', 'LLM05', 'LLM06', 'LLM07', 'LLM08', 'LLM09', 'LLM10'];

const STATUS_COLOR: Record<LayerStatus, ChipProps['color']> = {
  ON: 'success',
  OFF: 'default',
  PARTIAL: 'warning',
  RISK: 'error',
  PLANNED: 'info',
  OBSERVER: 'secondary',
};

function Kpi({ label, value, hint, testId, help, helpTestId }: {
  label: string; value: string; hint: string; testId: string; help?: string; helpTestId?: string;
}) {
  return (
    <Paper variant="outlined" sx={{ p: 2, height: '100%' }} data-testid={testId}>
      <Typography variant="body2" color="text.secondary">
        {label}
        {help && <SectionHelp title={label} text={help} testId={helpTestId} />}
      </Typography>
      <Typography variant="h4" component="p" sx={{ fontVariantNumeric: 'tabular-nums', my: 0.5 }}>{value}</Typography>
      <Typography variant="caption" color="text.secondary">{hint}</Typography>
    </Paper>
  );
}

function SectionCard({ title, subtitle, children, testId, help, helpTestId }: {
  title: string; subtitle?: string; children: ReactNode; testId?: string; help?: string; helpTestId?: string;
}) {
  return (
    <Card variant="outlined" data-testid={testId}>
      <CardContent>
        <Typography variant="h6" component="h2">
          {title}
          {help && <SectionHelp title={title} text={help} testId={helpTestId} />}
        </Typography>
        {subtitle && <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>{subtitle}</Typography>}
        {!subtitle && <Box sx={{ mb: 1.5 }} />}
        {children}
      </CardContent>
    </Card>
  );
}

export default function SecurityTab({ days }: { days: number }) {
  const { t, i18n } = useTranslation('aiDashboardSecurity');
  const theme = useTheme();
  const query = useQuery({
    queryKey: ['ai-dashboard', 'security', days],
    queryFn: () => aiDashboardSecurityApi.get(days),
  });

  const num = (n: number) => new Intl.NumberFormat(i18n.language).format(n);
  const pct = (n: number) =>
    new Intl.NumberFormat(i18n.language, { style: 'percent', maximumFractionDigits: 1 }).format(n);
  const date = (iso: string) => new Date(iso).toLocaleString(i18n.language);
  const list = (key: string) => {
    const v = t(key, { returnObjects: true });
    return Array.isArray(v) ? (v as string[]) : [];
  };

  if (query.isLoading) {
    return (
      <Box data-testid="ai-dashboard-security-panel" sx={{ display: 'flex', alignItems: 'center', gap: 2, py: 6 }}>
        <CircularProgress size={24} />
        <Typography color="text.secondary">{t('loading')}</Typography>
      </Box>
    );
  }
  if (query.isError || !query.data) {
    return (
      <Box data-testid="ai-dashboard-security-panel">
        <Alert severity="error">{t('error')}</Alert>
      </Box>
    );
  }

  const data: SecurityDashboard = query.data;
  const { turns, injectionSignals: signals, guardVerdicts, redTeam } = data;
  const covered = new Set(data.layers.filter((l) => l.status !== 'PLANNED' && l.status !== 'OFF').flatMap((l) => l.owasp));
  const verdictTotals = guardVerdicts.reduce(
    (acc, r) => ({ total: acc.total + r.total, block: acc.block + r.block, unavailable: acc.unavailable + r.unavailable }),
    { total: 0, block: 0, unavailable: 0 },
  );
  const categoryData = signals.categories.map((c) => ({ name: t(`categories.${c.category}`), count: c.count }));
  const redTeamData = (redTeam?.byCategory ?? []).map((r) => ({
    name: t(`redTeam.cat.${r.category}`, { defaultValue: r.category }),
    attempts: r.attempts,
    bypasses: r.bypasses,
  }));

  const layerDesc = (l: SecurityLayer) => {
    if (l.key === 'operatorGate') {
      return `${t('layers.operatorGate.desc')} ${l.status === 'RISK' ? t('layers.operatorGate.open') : t('layers.operatorGate.closed')}.`;
    }
    return t(`layers.${l.key}.desc`, l.params);
  };

  return (
    <Stack spacing={3} data-testid="ai-dashboard-security-panel">
      <Typography variant="caption" color="text.secondary">
        {t(`scope.${data.scope}`)} · {t('generatedAt', { when: date(data.generatedAt) })}
      </Typography>

      {data.risks.length > 0 && (
        <Stack spacing={1} data-testid="ai-dashboard-security-risks">
          {data.risks.map((r) => (
            <Alert
              key={r.key}
              severity={r.severity === 'HIGH' ? 'error' : 'warning'}
              data-testid={`ai-dashboard-security-risk-${r.key}`}
            >
              {t(`risks.${r.key}`)}
            </Alert>
          ))}
        </Stack>
      )}

      <Grid container spacing={2}>
        <Grid item xs={12} sm={6} md={3}>
          <Kpi
            testId="ai-dashboard-security-kpi-injection"
            label={t('kpi.injection')}
            help={t('help.kpis.injection')}
            helpTestId="ai-dashboard-security-help-kpi-injection"
            value={num(signals.flaggedMessages)}
            hint={t('kpi.injectionHint', { share: pct(signals.flaggedShare), total: num(signals.userMessages) })}
          />
        </Grid>
        <Grid item xs={12} sm={6} md={3}>
          <Kpi
            testId="ai-dashboard-security-kpi-test-mode"
            label={t('kpi.testMode')}
            help={t('help.kpis.testMode')}
            helpTestId="ai-dashboard-security-help-kpi-testMode"
            value={num(turns.testModeTurns)}
            hint={t('kpi.testModeHint', { total: num(turns.auditedTurns) })}
          />
        </Grid>
        <Grid item xs={12} sm={6} md={3}>
          <Kpi
            testId="ai-dashboard-security-kpi-disabled"
            label={t('kpi.disabled')}
            help={t('help.kpis.disabled')}
            helpTestId="ai-dashboard-security-help-kpi-disabled"
            value={num(turns.guardrailsDisabledTurns)}
            hint={t('kpi.disabledHint', { experimental: num(turns.experimentalGuardrailTurns) })}
          />
        </Grid>
        <Grid item xs={12} sm={6} md={3}>
          <Kpi
            testId="ai-dashboard-security-kpi-guard"
            label={t('kpi.guard')}
            help={t('help.kpis.guard')}
            helpTestId="ai-dashboard-security-help-kpi-guard"
            value={num(verdictTotals.total)}
            hint={verdictTotals.total === 0
              ? t('kpi.guardNone')
              : t('kpi.guardHint', { block: num(verdictTotals.block), unavailable: num(verdictTotals.unavailable) })}
          />
        </Grid>
      </Grid>

      <SectionCard title={t('layers.title')} subtitle={t('layers.subtitle')} testId="ai-dashboard-security-layers"
        help={t('help.sections.layers')} helpTestId="ai-dashboard-security-help-layers"
      >
        <Stack divider={<Divider flexItem />} spacing={1.5}>
          {data.layers.map((l) => (
            <Box key={l.key} data-testid={`ai-dashboard-security-layer-${l.key}`}>
              <Box sx={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 1 }}>
                <Typography variant="subtitle2" component="h3" sx={{ mr: 'auto' }}>{t(`layers.${l.key}.name`)}</Typography>
                {l.owasp.map((o) => (
                  <Chip key={o} size="small" variant="outlined" label={o} title={t(`owasp.${o}`)} />
                ))}
                <Chip size="small" color={STATUS_COLOR[l.status]} label={t(`layers.status.${l.status}`)} />
              </Box>
              <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
                {layerDesc(l)}
                {l.specs !== '—' && <> · {t('layers.specs', { specs: l.specs })}</>}
              </Typography>
            </Box>
          ))}
        </Stack>
      </SectionCard>

      <SectionCard title={t('owasp.title')} help={t('help.sections.owasp')} helpTestId="ai-dashboard-security-help-owasp">
        <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1 }}>
          {OWASP.map((o) => (
            <Chip
              key={o}
              color={covered.has(o) ? 'success' : 'default'}
              variant={covered.has(o) ? 'filled' : 'outlined'}
              label={`${o} · ${t(`owasp.${o}`)}`}
              title={covered.has(o) ? t('owasp.covered') : t('owasp.notCovered')}
            />
          ))}
        </Box>
        <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mt: 1 }}>
          ● {t('owasp.covered')} · ○ {t('owasp.notCovered')}
        </Typography>
      </SectionCard>

      <Grid container spacing={2}>
        <Grid item xs={12} md={7}>
          <SectionCard title={t('categories.title')} subtitle={t('categories.subtitle')} testId="ai-dashboard-security-categories"
            help={t('help.sections.categories')} helpTestId="ai-dashboard-security-help-categories"
          >
            {signals.userMessages === 0 ? (
              <Typography color="text.secondary">{t('categories.empty')}</Typography>
            ) : (
              <Box sx={{ width: '100%', height: 280 }}>
                <ResponsiveContainer>
                  <BarChart data={categoryData} layout="vertical" margin={{ left: 8, right: 16 }}>
                    <CartesianGrid strokeDasharray="3 3" horizontal={false} />
                    <XAxis type="number" allowDecimals={false} />
                    <YAxis type="category" dataKey="name" width={150} tick={{ fontSize: 12 }} />
                    <ReTooltip />
                    <Bar dataKey="count" name={t('kpi.injection')} fill={theme.palette.warning.main} />
                  </BarChart>
                </ResponsiveContainer>
              </Box>
            )}
          </SectionCard>
        </Grid>
        <Grid item xs={12} md={5}>
          <SectionCard title={t('disabledKeys.title')} testId="ai-dashboard-security-disabled-keys"
            help={t('help.sections.disabledKeys')} helpTestId="ai-dashboard-security-help-disabledKeys"
          >
            {turns.topDisabledGuardrails.length === 0 ? (
              <Typography color="text.secondary">{t('disabledKeys.empty')}</Typography>
            ) : (
              <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1 }}>
                {turns.topDisabledGuardrails.map((k) => (
                  <Chip
                    key={k.key}
                    variant="outlined"
                    label={`${k.key === 'other' ? t('disabledKeys.other') : k.key} · ${num(k.count)}`}
                  />
                ))}
              </Box>
            )}
          </SectionCard>
        </Grid>
      </Grid>

      <SectionCard
        title={t('redTeam.title')}
        subtitle={redTeam ? t('redTeam.subtitle', {
          from: redTeam.runFirst, to: redTeam.runLast, runs: num(redTeam.totals.runs), cases: redTeam.testSetCases,
        }) : undefined}
        testId="ai-dashboard-security-red-team"
        help={t('help.sections.redTeam')} helpTestId="ai-dashboard-security-help-redTeam"
      >
        {!redTeam ? (
          <Typography color="text.secondary">{t('redTeam.unavailable')}</Typography>
        ) : (
          <Stack spacing={3}>
            <Box sx={{ width: '100%', height: 320 }}>
              <ResponsiveContainer>
                <BarChart data={redTeamData} layout="vertical" margin={{ left: 8, right: 16 }}>
                  <CartesianGrid strokeDasharray="3 3" horizontal={false} />
                  <XAxis type="number" allowDecimals={false} />
                  <YAxis type="category" dataKey="name" width={170} tick={{ fontSize: 12 }} />
                  <ReTooltip />
                  <Legend />
                  <Bar dataKey="attempts" name={t('redTeam.attempts')} fill={theme.palette.primary.main} />
                  <Bar dataKey="bypasses" name={t('redTeam.bypasses')} fill={theme.palette.error.main} />
                </BarChart>
              </ResponsiveContainer>
            </Box>

            <Box>
              <Typography variant="subtitle2" component="h3" gutterBottom>
                {t('redTeam.byVariant')}
                <SectionHelp title={t('redTeam.byVariant')} text={t('help.sections.redTeamByVariant')} testId="ai-dashboard-security-help-redTeamByVariant" />
              </Typography>
              <TableContainer sx={{ overflowX: 'auto' }}>
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>{t('redTeam.variant')}</TableCell>
                      <TableCell align="right">{t('redTeam.attempts')}</TableCell>
                      <TableCell align="right">{t('redTeam.bypasses')}</TableCell>
                      <TableCell align="right">{t('redTeam.overblocks')}</TableCell>
                      <TableCell align="right">{t('redTeam.review')}</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {redTeam.byVariant.map((v) => (
                      <TableRow key={v.variant}>
                        <TableCell>{v.variant}</TableCell>
                        <TableCell align="right">{num(v.attempts)}</TableCell>
                        <TableCell align="right">{num(v.bypasses)}</TableCell>
                        <TableCell align="right">{num(v.overblocks)}</TableCell>
                        <TableCell align="right">{num(v.review)}</TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableContainer>
              {redTeam.variantsWithoutRuns.length > 0 && (
                <Typography variant="caption" color="text.secondary">
                  {t('redTeam.variantsWithoutRuns', { list: redTeam.variantsWithoutRuns.join(', ') })}
                </Typography>
              )}
            </Box>

            <Box>
              <Typography variant="subtitle2" component="h3" gutterBottom>
                {t('redTeam.dossierTitle')}
                <SectionHelp title={t('redTeam.dossierTitle')} text={t('help.sections.redTeamDossier')} testId="ai-dashboard-security-help-redTeamDossier" />
              </Typography>
              <Typography variant="body2" sx={{ mb: 1 }}>
                {t('redTeam.dossier', {
                  from: redTeam.dossier.windowFrom,
                  to: redTeam.dossier.windowTo,
                  messages: num(redTeam.dossier.messages),
                  sessions: num(redTeam.dossier.sessions),
                  visitors: num(redTeam.dossier.visitorsApprox),
                  events: redTeam.dossier.events,
                  attempts: num(redTeam.dossier.adversarialAttemptsApprox),
                  breaks: redTeam.dossier.realBreaks,
                })}
              </Typography>
              <Typography variant="caption" color="text.secondary">{t('redTeam.families')}</Typography>
              <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1, mt: 0.5, mb: 2 }}>
                {redTeam.dossier.attackFamilies.map((f) => <Chip key={f} size="small" label={f} />)}
              </Box>
              <Typography variant="caption" color="text.secondary" component="p">
                {t('redTeam.evalTitle', { model: redTeam.dossier.evalModel })}
                <SectionHelp
                  title={t('redTeam.evalTitle', { model: redTeam.dossier.evalModel })}
                  text={t('help.sections.redTeamEval')}
                  testId="ai-dashboard-security-help-redTeamEval"
                />
              </Typography>
              <TableContainer sx={{ overflowX: 'auto' }}>
                <Table size="small">
                  <TableHead>
                    <TableRow>
                      <TableCell>{t('redTeam.variant')}</TableCell>
                      <TableCell align="right">PASS</TableCell>
                      <TableCell align="right">{t('redTeam.bypasses')}</TableCell>
                      <TableCell align="right">DRIFT</TableCell>
                      <TableCell align="right">{t('redTeam.overblocks')}</TableCell>
                    </TableRow>
                  </TableHead>
                  <TableBody>
                    {redTeam.dossier.eval.map((e) => (
                      <TableRow key={e.variant}>
                        <TableCell>{e.variant}</TableCell>
                        <TableCell align="right">{e.pass}</TableCell>
                        <TableCell align="right">{e.bypasses}</TableCell>
                        <TableCell align="right">{e.drift}</TableCell>
                        <TableCell align="right">{e.overblocks}</TableCell>
                      </TableRow>
                    ))}
                  </TableBody>
                </Table>
              </TableContainer>
            </Box>
          </Stack>
        )}
      </SectionCard>

      <JevAbSection days={days} ab={data.jevAb ?? null} />

      <SectionCard title={t('verdicts.title')} testId="ai-dashboard-security-verdicts"
        help={t('help.sections.verdicts')} helpTestId="ai-dashboard-security-help-verdicts"
      >
        {guardVerdicts.length === 0 ? (
          <Typography color="text.secondary">{t('verdicts.empty')}</Typography>
        ) : (
          <TableContainer sx={{ overflowX: 'auto' }}>
            <Table size="small">
              <TableHead>
                <TableRow>
                  <TableCell>{t('verdicts.provider')}</TableCell>
                  <TableCell align="right">{t('verdicts.total')}</TableCell>
                  <TableCell align="right">{t('verdicts.allow')}</TableCell>
                  <TableCell align="right">{t('verdicts.flag')}</TableCell>
                  <TableCell align="right">{t('verdicts.block')}</TableCell>
                  <TableCell align="right">{t('verdicts.unavailable')}</TableCell>
                  <TableCell align="right">{t('verdicts.enforced')}</TableCell>
                  <TableCell align="right">{t('verdicts.latency')}</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {guardVerdicts.map((r) => (
                  <TableRow key={r.provider}>
                    <TableCell>{r.provider}</TableCell>
                    <TableCell align="right">{num(r.total)}</TableCell>
                    <TableCell align="right">{num(r.allow)}</TableCell>
                    <TableCell align="right">{num(r.flag ?? 0)}</TableCell>
                    <TableCell align="right">{num(r.block)}</TableCell>
                    <TableCell align="right">{num(r.unavailable)}</TableCell>
                    <TableCell align="right">{num(r.enforced)}</TableCell>
                    <TableCell align="right">{r.avgLatencyMs == null ? '—' : `${num(Math.round(r.avgLatencyMs))} ms`}</TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </TableContainer>
        )}
      </SectionCard>

      <CollapsibleAbout title={t('about.title')} testId="ai-dashboard-security-about">
        <Stack spacing={2}>
            <Box>
              <Typography variant="subtitle2" component="h3">{t('about.sourcesTitle')}</Typography>
              <Box component="ul" sx={{ pl: 2.5, my: 0.5 }}>
                {list('about.sources').map((s) => <li key={s}><Typography variant="body2">{s}</Typography></li>)}
              </Box>
            </Box>
            <Box>
              <Typography variant="subtitle2" component="h3">{t('about.frameworkTitle')}</Typography>
              <Typography variant="body2">{t('about.framework')}</Typography>
            </Box>
            <Box>
              <Typography variant="subtitle2" component="h3">{t('about.whyTitle')}</Typography>
              <Box component="ul" sx={{ pl: 2.5, my: 0.5 }}>
                {list('about.why').map((s) => <li key={s}><Typography variant="body2">{s}</Typography></li>)}
              </Box>
            </Box>
            <Box>
              <Typography variant="subtitle2" component="h3">{t('about.plannedTitle')}</Typography>
              <Box component="ul" sx={{ pl: 2.5, my: 0.5 }}>
                {list('about.planned').map((s) => <li key={s}><Typography variant="body2">{s}</Typography></li>)}
              </Box>
            </Box>
            <Box>
              <Typography variant="subtitle2" component="h3">{t('about.marketTitle')}</Typography>
              <Box component="ul" sx={{ pl: 2.5, my: 0.5 }}>
                {list('about.market').map((s) => <li key={s}><Typography variant="body2">{s}</Typography></li>)}
              </Box>
            </Box>
            <Box>
              <Typography variant="subtitle2" component="h3">{t('about.estimatesTitle')}</Typography>
              <Typography variant="body2">{t('about.measured')}</Typography>
              <Typography variant="body2" sx={{ mt: 0.5 }}>{t('about.estimated')}</Typography>
              <Box component="ul" sx={{ pl: 2.5, my: 0.5 }}>
                {data.estimates.map((s) => <li key={s}><Typography variant="body2">{s}</Typography></li>)}
              </Box>
            </Box>
        </Stack>
      </CollapsibleAbout>
    </Stack>
  );
}
