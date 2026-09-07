import React from 'react';
import { Stack, Tooltip, Typography, Box } from '@mui/material';
import VisibilityIcon from '@mui/icons-material/Visibility';
import ChatBubbleOutlineIcon from '@mui/icons-material/ChatBubbleOutline';
import HowToRegIcon from '@mui/icons-material/HowToReg';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { jobPostingApi } from '../../api/jobPostingApi';

interface Props {
  jobId: number;
  /** When true, render a more verbose horizontal card (used on the edit page header). */
  variant?: 'compact' | 'card';
}

/**
 * Wave 36 — render visits / interviews / applications for a single
 * job. Backend caches behind a 30s Caffeine TTL; React Query keeps the
 * client-side cache aligned (staleTime 30s) so a refresh of the list
 * page doesn't fan out N HTTP calls.
 *
 * <p>v1 accepts the N+1 fetch on the list page; we'll batch when the
 * recruiter has > 100 jobs (per spec).
 */
export const JobMetricsChips: React.FC<Props> = ({ jobId, variant = 'compact' }) => {
  const { t } = useTranslation('jobs');
  const { data, isLoading, isError } = useQuery({
    queryKey: ['job-metrics', jobId],
    queryFn: () => jobPostingApi.getMetrics(jobId),
    staleTime: 30_000,
    refetchOnWindowFocus: false,
  });

  if (isError) {
    return (
      <Typography variant="caption" color="text.disabled" data-testid={`job-metrics-error-${jobId}`}>
        —
      </Typography>
    );
  }

  const visits = isLoading ? '…' : data?.visits ?? 0;
  const interviews = isLoading ? '…' : data?.interviews ?? 0;
  const applications = isLoading ? '…' : data?.applications ?? 0;

  if (variant === 'card') {
    return (
      <Box
        sx={{
          display: 'flex',
          flexWrap: 'wrap',
          gap: 3,
          alignItems: 'center',
        }}
        data-testid={`job-metrics-card-${jobId}`}
      >
        <MetricItem
          icon={<VisibilityIcon fontSize="small" />}
          value={visits}
          label={t('metrics.visits')}
          testId={`job-metrics-visits-${jobId}`}
        />
        <MetricItem
          icon={<ChatBubbleOutlineIcon fontSize="small" />}
          value={interviews}
          label={t('metrics.interviews')}
          testId={`job-metrics-interviews-${jobId}`}
        />
        <MetricItem
          icon={<HowToRegIcon fontSize="small" />}
          value={applications}
          label={t('metrics.applications')}
          testId={`job-metrics-applications-${jobId}`}
        />
      </Box>
    );
  }

  return (
    <Stack
      direction="row"
      spacing={1}
      alignItems="center"
      data-testid={`job-metrics-${jobId}`}
    >
      <Tooltip title={t('metrics.visits') as string}>
        <Stack direction="row" alignItems="center" spacing={0.25} data-testid={`job-metrics-visits-${jobId}`}>
          <VisibilityIcon fontSize="inherit" sx={{ color: 'text.secondary', fontSize: 14 }} />
          <Typography variant="caption" color="text.secondary">{visits}</Typography>
        </Stack>
      </Tooltip>
      <Tooltip title={t('metrics.interviews') as string}>
        <Stack direction="row" alignItems="center" spacing={0.25} data-testid={`job-metrics-interviews-${jobId}`}>
          <ChatBubbleOutlineIcon fontSize="inherit" sx={{ color: 'text.secondary', fontSize: 14 }} />
          <Typography variant="caption" color="text.secondary">{interviews}</Typography>
        </Stack>
      </Tooltip>
      <Tooltip title={t('metrics.applications') as string}>
        <Stack direction="row" alignItems="center" spacing={0.25} data-testid={`job-metrics-applications-${jobId}`}>
          <HowToRegIcon fontSize="inherit" sx={{ color: 'text.secondary', fontSize: 14 }} />
          <Typography variant="caption" color="text.secondary">{applications}</Typography>
        </Stack>
      </Tooltip>
    </Stack>
  );
};

interface MetricItemProps {
  icon: React.ReactNode;
  value: number | string;
  label: string;
  testId: string;
}

const MetricItem: React.FC<MetricItemProps> = ({ icon, value, label, testId }) => (
  <Stack direction="row" alignItems="center" spacing={1} data-testid={testId}>
    <Box sx={{ color: 'primary.main', display: 'flex' }}>{icon}</Box>
    <Box>
      <Typography variant="h6" fontWeight={600} lineHeight={1.1}>{value}</Typography>
      <Typography variant="caption" color="text.secondary">{label}</Typography>
    </Box>
  </Stack>
);

export default JobMetricsChips;
