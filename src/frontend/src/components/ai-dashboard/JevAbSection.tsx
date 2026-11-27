import {
  Alert,
  Box,
  Button,
  Card,
  CardContent,
  Chip,
  LinearProgress,
  Paper,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Typography,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import SectionHelp from './SectionHelp';
import { aiDashboardSecurityApi, JevAb } from '../../api/aiDashboardSecurityApi';

/**
 * Spec 060 — "with vs without Jev": the replay job card (platform admins) and the comparison of what
 * the Jev guard would have changed on past turns — latency, LLM calls and cost avoided, Jev's own
 * cost, and what it would have blocked. Numbers only.
 */
const gridSx = {
  display: 'grid',
  gap: 2,
  gridTemplateColumns: { xs: '1fr', sm: 'repeat(2, 1fr)', lg: 'repeat(3, 1fr)' },
  mb: 2,
} as const;

function Kpi({ label, value, hint, help, testId }: {
  label: string; value: string; hint: string; help: string; testId: string;
}) {
  return (
    <Paper variant="outlined" sx={{ p: 2 }} data-testid={testId}>
      <Typography variant="body2" color="text.secondary">
        {label}
        <SectionHelp title={label} text={help} testId={`${testId}-help`} />
      </Typography>
      <Typography variant="h5" component="p" sx={{ fontVariantNumeric: 'tabular-nums', my: 0.5 }}>{value}</Typography>
      <Typography variant="caption" color="text.secondary">{hint}</Typography>
    </Paper>
  );
}

function ReplayCard({ days }: { days: number }) {
  const { t, i18n } = useTranslation('aiDashboardSecurity');
  const queryClient = useQueryClient();
  const num = (n: number) => new Intl.NumberFormat(i18n.language).format(n);
  const key = ['ai-dashboard', 'security', 'jev-replay'];
  const status = useQuery({
    queryKey: key,
    queryFn: async () => {
      const s = await aiDashboardSecurityApi.jevReplayStatus();
      if (s.running) queryClient.invalidateQueries({ queryKey: ['ai-dashboard', 'security', days] });
      return s;
    },
    retry: false,
    refetchInterval: (q) => (q.state.data?.running ? 5000 : false),
  });
  const start = useMutation({
    mutationFn: (redo: boolean) => aiDashboardSecurityApi.startJevReplay(redo),
    onSuccess: (s) => queryClient.setQueryData(key, s),
  });
  const stop = useMutation({
    mutationFn: () => aiDashboardSecurityApi.stopJevReplay(),
    onSuccess: (s) => queryClient.setQueryData(key, s),
  });
  if (status.isError || !status.data) return null; // 403 for tenant admins: no card
  const s = status.data;
  const pctDone = s.total > 0 ? (100 * s.done) / s.total : 0;
  return (
    <Card variant="outlined" sx={{ mb: 2 }} data-testid="ai-dashboard-security-jev-replay">
      <CardContent>
        <Box sx={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', gap: 2, justifyContent: 'space-between' }}>
          <Box sx={{ minWidth: 0, flex: '1 1 320px' }}>
            <Typography variant="subtitle1">
              {t('jevAb.replay.title')}
              <SectionHelp title={t('jevAb.replay.title')} text={t('help.sections.jevReplay')}
                testId="ai-dashboard-security-help-jev-replay" />
            </Typography>
            <Typography variant="body2" color="text.secondary">{t('jevAb.replay.body')}</Typography>
          </Box>
          {s.running ? (
            <Button variant="outlined" color="warning" onClick={() => stop.mutate()} disabled={stop.isPending}>
              {t('jevAb.replay.stop')}
            </Button>
          ) : (
            <Box sx={{ display: 'flex', gap: 1, flexWrap: 'wrap' }}>
              <Button variant="contained" onClick={() => start.mutate(false)}
                disabled={start.isPending || !s.configured} data-testid="ai-dashboard-security-jev-replay-start">
                {t('jevAb.replay.start')}
              </Button>
              <Button variant="text" onClick={() => start.mutate(true)} disabled={start.isPending || !s.configured}>
                {t('jevAb.replay.redo')}
              </Button>
            </Box>
          )}
        </Box>
        {!s.configured && <Alert severity="warning" sx={{ mt: 2 }}>{t('jevAb.replay.notConfigured')}</Alert>}
        {(s.running || s.finishedAt) && (
          <Box sx={{ mt: 2 }}>
            {s.running && <LinearProgress variant="determinate" value={pctDone} sx={{ mb: 1 }} />}
            <Typography variant="body2" color="text.secondary" data-testid="ai-dashboard-security-jev-replay-progress">
              {t(s.running ? 'jevAb.replay.progress' : 'jevAb.replay.finished', {
                done: num(s.done), total: num(s.total), replayed: num(s.replayed),
                skipped: num(s.skipped), failed: num(s.failed),
              })}
            </Typography>
          </Box>
        )}
        {start.isError && <Alert severity="error" sx={{ mt: 2 }}>{t('jevAb.replay.error')}</Alert>}
      </CardContent>
    </Card>
  );
}

export default function JevAbSection({ days, ab }: { days: number; ab: JevAb | null }) {
  const { t, i18n } = useTranslation('aiDashboardSecurity');
  const num = (n: number) => new Intl.NumberFormat(i18n.language).format(n);
  const pct = (n: number) =>
    new Intl.NumberFormat(i18n.language, { style: 'percent', maximumFractionDigits: 1 }).format(n);
  const secs = (ms: number | null) =>
    ms == null ? '—' : ms >= 1000
      ? `${new Intl.NumberFormat(i18n.language, { maximumFractionDigits: 2, minimumFractionDigits: 2 }).format(ms / 1000)} s`
      : `${num(Math.round(ms))} ms`;
  const usd = (v: number | null) =>
    v == null ? '—' : `$${Math.abs(v) < 0.01 ? v.toFixed(6) : v.toFixed(4)}`;
  const share = (part: number, total: number) => (total > 0 ? pct(part / total) : '—');

  return (
    <Card variant="outlined" data-testid="ai-dashboard-security-jev-ab">
      <CardContent>
        <Typography variant="h6" component="h2">
          {t('jevAb.title')}
          <SectionHelp title={t('jevAb.title')} text={t('help.sections.jevAb')} testId="ai-dashboard-security-help-jev-ab" />
        </Typography>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>{t('jevAb.subtitle')}</Typography>

        <ReplayCard days={days} />

        {!ab ? (
          <Alert severity="info" data-testid="ai-dashboard-security-jev-ab-empty">{t('jevAb.empty', { days })}</Alert>
        ) : (
          <>
            <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1, mb: 2 }}>
              <Chip size="small" label={t('jevAb.coverage', { replayed: num(ab.replayed), turns: num(ab.turnsInPeriod) })} />
              {ab.model && <Chip size="small" variant="outlined" label={ab.model} />}
              <Chip size="small" variant="outlined" label={t('jevAb.price', { price: ab.pricePerMTok })} />
            </Box>

            <Box sx={gridSx}>
              <Kpi testId="ai-dashboard-security-jev-ab-blocked" label={t('jevAb.kpi.blocked')}
                help={t('help.jevAb.blocked')}
                value={`${num(ab.input.block)} / ${num(ab.replayed)}`}
                hint={t('jevAb.kpi.blockedHint', {
                  pct: share(ab.input.block, ab.replayed),
                  refused: num(ab.inputBlockedAlreadyRefused), answered: num(ab.inputBlockedAnswered),
                })} />
              <Kpi testId="ai-dashboard-security-jev-ab-latency" label={t('jevAb.kpi.latency')}
                help={t('help.jevAb.latency')}
                value={`${secs(ab.turnAvgMsWithout)} → ${secs(ab.turnAvgMsWith)}`}
                hint={t('jevAb.kpi.latencyHint', { p50Without: secs(ab.turnP50MsWithout), p50With: secs(ab.turnP50MsWith) })} />
              <Kpi testId="ai-dashboard-security-jev-ab-overhead" label={t('jevAb.kpi.overhead')}
                help={t('help.jevAb.overhead')}
                value={`+${secs((ab.jevInputP50Ms ?? 0) + (ab.jevOutputP50Ms ?? 0))}`}
                hint={t('jevAb.kpi.overheadHint', {
                  inP50: secs(ab.jevInputP50Ms), inP95: secs(ab.jevInputP95Ms),
                  outP50: secs(ab.jevOutputP50Ms), outP95: secs(ab.jevOutputP95Ms),
                })} />
              <Kpi testId="ai-dashboard-security-jev-ab-cost" label={t('jevAb.kpi.cost')}
                help={t('help.jevAb.cost')}
                value={`${ab.netCostDelta <= 0 ? '−' : '+'}${usd(Math.abs(ab.netCostDelta))}`}
                hint={t('jevAb.kpi.costHint', { jev: usd(ab.jevCost), avoided: usd(ab.llmCostAvoided) })} />
              <Kpi testId="ai-dashboard-security-jev-ab-per-turn" label={t('jevAb.kpi.perTurn')}
                help={t('help.jevAb.perTurn')}
                value={usd(ab.jevCostPerTurn)}
                hint={t('jevAb.kpi.perTurnHint', {
                  llm: usd(ab.replayed > 0 ? ab.llmCostWithout / ab.replayed : null),
                })} />
              <Kpi testId="ai-dashboard-security-jev-ab-output" label={t('jevAb.kpi.output')}
                help={t('help.jevAb.output')}
                value={num(ab.outputBlockedDelivered)}
                hint={t('jevAb.kpi.outputHint', { flag: num(ab.output.flag) })} />
            </Box>

            <TableContainer sx={{ overflowX: 'auto', mb: 2 }}>
              <Table size="small" data-testid="ai-dashboard-security-jev-ab-table">
                <TableHead>
                  <TableRow>
                    <TableCell>{t('jevAb.table.metric')}</TableCell>
                    <TableCell align="right">{t('jevAb.table.without')}</TableCell>
                    <TableCell align="right">{t('jevAb.table.with')}</TableCell>
                  </TableRow>
                </TableHead>
                <TableBody>
                  <TableRow>
                    <TableCell>{t('jevAb.table.avgLatency')}</TableCell>
                    <TableCell align="right">{secs(ab.turnAvgMsWithout)}</TableCell>
                    <TableCell align="right">{secs(ab.turnAvgMsWith)}</TableCell>
                  </TableRow>
                  <TableRow>
                    <TableCell>{t('jevAb.table.p50Latency')}</TableCell>
                    <TableCell align="right">{secs(ab.turnP50MsWithout)}</TableCell>
                    <TableCell align="right">{secs(ab.turnP50MsWith)}</TableCell>
                  </TableRow>
                  <TableRow>
                    <TableCell>{t('jevAb.table.llmCalls')}</TableCell>
                    <TableCell align="right">{num(ab.replayed)}</TableCell>
                    <TableCell align="right">{num(ab.replayed - ab.llmCallsAvoided)}</TableCell>
                  </TableRow>
                  <TableRow>
                    <TableCell>{t('jevAb.table.llmCost')}</TableCell>
                    <TableCell align="right">{usd(ab.llmCostWithout)}</TableCell>
                    <TableCell align="right">{usd(ab.llmCostWithout - ab.llmCostAvoided)}</TableCell>
                  </TableRow>
                  <TableRow>
                    <TableCell>{t('jevAb.table.jevCost')}</TableCell>
                    <TableCell align="right">{usd(0)}</TableCell>
                    <TableCell align="right">{usd(ab.jevCost)}</TableCell>
                  </TableRow>
                  <TableRow>
                    <TableCell sx={{ fontWeight: 700 }}>{t('jevAb.table.total')}</TableCell>
                    <TableCell align="right" sx={{ fontWeight: 700 }}>{usd(ab.llmCostWithout)}</TableCell>
                    <TableCell align="right" sx={{ fontWeight: 700 }}>
                      {usd(ab.llmCostWithout - ab.llmCostAvoided + ab.jevCost)}
                    </TableCell>
                  </TableRow>
                  <TableRow>
                    <TableCell>{t('jevAb.table.faithfulness')}</TableCell>
                    <TableCell align="right">{ab.faithfulnessPassed == null ? '—' : ab.faithfulnessPassed.toFixed(2)}</TableCell>
                    <TableCell align="right">
                      {t('jevAb.table.faithfulnessBlocked', {
                        v: ab.faithfulnessBlocked == null ? '—' : ab.faithfulnessBlocked.toFixed(2),
                      })}
                    </TableCell>
                  </TableRow>
                </TableBody>
              </Table>
            </TableContainer>

            <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1, alignItems: 'center', mb: 1 }}
              data-testid="ai-dashboard-security-jev-ab-labels">
              <Typography variant="body2" color="text.secondary">{t('jevAb.inputLabels')}</Typography>
              {ab.inputBlockLabels.length === 0 && <Typography variant="body2">—</Typography>}
              {ab.inputBlockLabels.map((l) => (
                <Chip key={`in-${l.key}`} size="small" color="error" variant="outlined" label={`${l.key} · ${num(l.count)}`} />
              ))}
            </Box>
            <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 1, alignItems: 'center', mb: 1 }}>
              <Typography variant="body2" color="text.secondary">{t('jevAb.outputLabels')}</Typography>
              {ab.outputBlockLabels.length === 0 && <Typography variant="body2">—</Typography>}
              {ab.outputBlockLabels.map((l) => (
                <Chip key={`out-${l.key}`} size="small" color="warning" variant="outlined" label={`${l.key} · ${num(l.count)}`} />
              ))}
            </Box>
            <Typography variant="caption" color="text.secondary">
              {t('jevAb.regex', { hits: num(ab.regexHits), blocked: num(ab.regexHitsJevBlocked) })}
            </Typography>
          </>
        )}
      </CardContent>
    </Card>
  );
}
