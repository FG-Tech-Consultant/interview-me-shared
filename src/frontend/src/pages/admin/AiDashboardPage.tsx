import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Box, Tab, Tabs, ToggleButton, ToggleButtonGroup, Typography } from '@mui/material';
import CostsTab from '../../components/ai-dashboard/CostsTab';
import QualityTab from '../../components/ai-dashboard/QualityTab';
import SecurityTab from '../../components/ai-dashboard/SecurityTab';

/** Spec 057 — admin AI dashboard: costs, quality and security, each with its data provenance. */
const TABS = ['costs', 'quality', 'security'] as const;
const PERIODS = [7, 30, 90];

export default function AiDashboardPage() {
  const { t } = useTranslation('aiDashboard');
  const [tab, setTab] = useState<(typeof TABS)[number]>('costs');
  const [days, setDays] = useState(30);

  return (
    <Box sx={{ p: { xs: 2, md: 3 } }}>
      <Box sx={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', gap: 2, mb: 2 }}>
        <Box>
          <Typography variant="h4" component="h1">{t('title')}</Typography>
          <Typography variant="body2" color="text.secondary">{t('subtitle')}</Typography>
        </Box>
        <ToggleButtonGroup
          size="small"
          exclusive
          value={days}
          onChange={(_, v) => v && setDays(v)}
          aria-label={t('period')}
        >
          {PERIODS.map((d) => (
            <ToggleButton key={d} value={d} data-testid={`ai-dashboard-period-${d}`}>
              {t('days', { count: d })}
            </ToggleButton>
          ))}
        </ToggleButtonGroup>
      </Box>
      <Tabs value={tab} onChange={(_, v) => setTab(v)} sx={{ mb: 3 }} variant="scrollable">
        {TABS.map((k) => (
          <Tab key={k} value={k} label={t(`tabs.${k}`)} data-testid={`ai-dashboard-tab-${k}`} />
        ))}
      </Tabs>
      {tab === 'costs' && <CostsTab days={days} />}
      {tab === 'quality' && <QualityTab days={days} />}
      {tab === 'security' && <SecurityTab days={days} />}
    </Box>
  );
}
