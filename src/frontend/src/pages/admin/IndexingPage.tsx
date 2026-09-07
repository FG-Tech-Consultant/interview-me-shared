import React, { useState } from 'react';
import {
  Box,
  Typography,
  Paper,
  Stack,
  Button,
  TextField,
  Divider,
  Chip,
  Table,
  TableBody,
  TableCell,
  TableContainer,
  TableHead,
  TableRow,
  Alert,
  Tooltip,
} from '@mui/material';
import AutorenewIcon from '@mui/icons-material/Autorenew';
import StorageIcon from '@mui/icons-material/Storage';
import PersonSearchIcon from '@mui/icons-material/PersonSearch';
import WorkOutlineIcon from '@mui/icons-material/WorkOutline';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { indexingApi, ReindexJob, ReindexStatus } from '../../api/indexingApi';
import { useToast } from '../../hooks/useToast';

const statusColor: Record<ReindexStatus, 'info' | 'success' | 'error'> = {
  RUNNING: 'info',
  COMPLETED: 'success',
  FAILED: 'error',
};

/**
 * v1.63.0 — ADMIN-only RAG indexing controls. Trigger a full base reindex
 * (purge-then-rebuild every profile + job posting), or a scoped reindex of a
 * single profile or job posting, and watch async job progress live.
 */
const IndexingPage: React.FC = () => {
  const { t } = useTranslation('admin');
  const queryClient = useQueryClient();
  const toast = useToast();

  const [profileId, setProfileId] = useState('');
  const [jobPostingId, setJobPostingId] = useState('');

  const jobsQuery = useQuery({
    queryKey: ['reindex', 'jobs'],
    queryFn: indexingApi.listJobs,
    // Poll while anything is still running so the table updates live.
    refetchInterval: (query) => {
      const data = query.state.data as ReindexJob[] | undefined;
      return data?.some((j) => j.status === 'RUNNING') ? 2000 : false;
    },
  });

  const onStarted = (label: string) => {
    toast.success(t('indexing.started', { defaultValue: 'Reindex started: {{label}}', label }));
    queryClient.invalidateQueries({ queryKey: ['reindex', 'jobs'] });
  };
  const onFail = (err: { response?: { data?: { message?: string } } }) => {
    toast.error(err?.response?.data?.message || t('indexing.failed', { defaultValue: 'Failed to start reindex' }));
  };

  const allMutation = useMutation({
    mutationFn: indexingApi.reindexAll,
    onSuccess: () => onStarted(t('indexing.scope.ALL', { defaultValue: 'Entire base' })),
    onError: onFail,
  });
  const profileMutation = useMutation({
    mutationFn: (id: number) => indexingApi.reindexProfile(id),
    onSuccess: () => onStarted(t('indexing.scope.PROFILE', { defaultValue: 'Profile' })),
    onError: onFail,
  });
  const jobPostingMutation = useMutation({
    mutationFn: (id: number) => indexingApi.reindexJobPosting(id),
    onSuccess: () => onStarted(t('indexing.scope.JOB_POSTING', { defaultValue: 'Job posting' })),
    onError: onFail,
  });

  const handleAll = () => {
    if (window.confirm(t('indexing.confirmAll', {
      defaultValue: 'Reindex the ENTIRE base? This purges all embeddings and chunks, then rebuilds them. It runs in the background.',
    }))) {
      allMutation.mutate();
    }
  };

  const profileIdNum = Number(profileId);
  const jobPostingIdNum = Number(jobPostingId);
  const profileIdValid = profileId.trim() !== '' && Number.isInteger(profileIdNum) && profileIdNum > 0;
  const jobPostingIdValid = jobPostingId.trim() !== '' && Number.isInteger(jobPostingIdNum) && jobPostingIdNum > 0;

  const fmt = (iso: string | null) => (iso ? new Date(iso).toLocaleString() : '—');
  const summarize = (j: ReindexJob) => {
    const c = j.counts;
    return `p:${c.profiles} s:${c.skills} j:${c.jobs} e:${c.education} pr:${c.projects} st:${c.stories} jp:${c.jobPostings}`;
  };

  return (
    <Box>
      <Typography variant="h4" gutterBottom>
        {t('indexing.title', { defaultValue: 'Indexing' })}
      </Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 3 }}>
        {t('indexing.subtitle', {
          defaultValue:
            'Rebuild the RAG search index (embeddings + chunks). Every run is asynchronous — start it and watch progress below.',
        })}
      </Typography>

      <Stack direction={{ xs: 'column', md: 'row' }} spacing={3} sx={{ mb: 4 }}>
        {/* Reindex ALL */}
        <Paper sx={{ p: 3, flex: 1 }} data-testid="reindex-all-card">
          <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
            <StorageIcon color="primary" />
            <Typography variant="h6">{t('indexing.allTitle', { defaultValue: 'Reindex entire base' })}</Typography>
          </Stack>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            {t('indexing.allHelp', {
              defaultValue: 'Purge every embedding + chunk across all tenants, then rebuild from live data. Use to clear stale/orphaned content.',
            })}
          </Typography>
          <Button
            variant="contained"
            color="warning"
            startIcon={<AutorenewIcon />}
            disabled={allMutation.isPending}
            onClick={handleAll}
            data-testid="reindex-all-btn"
          >
            {t('indexing.reindexAll', { defaultValue: 'Reindex everything' })}
          </Button>
        </Paper>

        {/* Reindex by Profile */}
        <Paper sx={{ p: 3, flex: 1 }} data-testid="reindex-profile-card">
          <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
            <PersonSearchIcon color="primary" />
            <Typography variant="h6">{t('indexing.profileTitle', { defaultValue: 'Reindex one profile' })}</Typography>
          </Stack>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            {t('indexing.profileHelp', { defaultValue: 'Rebuild summary, skills, experiences, education, projects and stories for a single profile id.' })}
          </Typography>
          <Stack direction="row" spacing={1}>
            <TextField
              size="small"
              label={t('indexing.profileId', { defaultValue: 'Profile ID' })}
              value={profileId}
              onChange={(e) => setProfileId(e.target.value.replace(/[^0-9]/g, ''))}
              inputProps={{ 'data-testid': 'reindex-profile-input', inputMode: 'numeric' }}
            />
            <Button
              variant="contained"
              disabled={!profileIdValid || profileMutation.isPending}
              onClick={() => profileMutation.mutate(profileIdNum)}
              data-testid="reindex-profile-btn"
            >
              {t('indexing.reindex', { defaultValue: 'Reindex' })}
            </Button>
          </Stack>
        </Paper>

        {/* Reindex by Job Posting */}
        <Paper sx={{ p: 3, flex: 1 }} data-testid="reindex-job-posting-card">
          <Stack direction="row" spacing={1} alignItems="center" sx={{ mb: 1 }}>
            <WorkOutlineIcon color="primary" />
            <Typography variant="h6">{t('indexing.jobPostingTitle', { defaultValue: 'Reindex one job posting' })}</Typography>
          </Stack>
          <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
            {t('indexing.jobPostingHelp', { defaultValue: 'Rebuild the separate-scope index entry for a single job posting (vaga) id.' })}
          </Typography>
          <Stack direction="row" spacing={1}>
            <TextField
              size="small"
              label={t('indexing.jobPostingId', { defaultValue: 'Job posting ID' })}
              value={jobPostingId}
              onChange={(e) => setJobPostingId(e.target.value.replace(/[^0-9]/g, ''))}
              inputProps={{ 'data-testid': 'reindex-job-posting-input', inputMode: 'numeric' }}
            />
            <Button
              variant="contained"
              disabled={!jobPostingIdValid || jobPostingMutation.isPending}
              onClick={() => jobPostingMutation.mutate(jobPostingIdNum)}
              data-testid="reindex-job-posting-btn"
            >
              {t('indexing.reindex', { defaultValue: 'Reindex' })}
            </Button>
          </Stack>
        </Paper>
      </Stack>

      <Divider sx={{ mb: 2 }} />

      <Typography variant="h6" gutterBottom>
        {t('indexing.recentJobs', { defaultValue: 'Recent reindex jobs' })}
      </Typography>

      {jobsQuery.isError && (
        <Alert severity="error" sx={{ mb: 2 }}>
          {t('indexing.loadError', { defaultValue: 'Failed to load reindex jobs.' })}
        </Alert>
      )}

      <TableContainer component={Paper} data-testid="reindex-jobs-table">
        <Table size="small">
          <TableHead>
            <TableRow>
              <TableCell>{t('indexing.col.scope', { defaultValue: 'Scope' })}</TableCell>
              <TableCell>{t('indexing.col.target', { defaultValue: 'Target' })}</TableCell>
              <TableCell>{t('indexing.col.status', { defaultValue: 'Status' })}</TableCell>
              <TableCell>{t('indexing.col.counts', { defaultValue: 'Counts' })}</TableCell>
              <TableCell>{t('indexing.col.started', { defaultValue: 'Started' })}</TableCell>
              <TableCell>{t('indexing.col.finished', { defaultValue: 'Finished' })}</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {(jobsQuery.data ?? []).length === 0 && (
              <TableRow>
                <TableCell colSpan={6} align="center" sx={{ color: 'text.secondary', py: 3 }}>
                  {t('indexing.noJobs', { defaultValue: 'No reindex jobs yet.' })}
                </TableCell>
              </TableRow>
            )}
            {(jobsQuery.data ?? []).map((j) => (
              <TableRow key={j.id} data-testid={`reindex-job-row-${j.id}`}>
                <TableCell>{t(`indexing.scope.${j.scope}`, { defaultValue: j.scope })}</TableCell>
                <TableCell>{j.targetId ?? '—'}</TableCell>
                <TableCell>
                  <Chip size="small" color={statusColor[j.status]} label={j.status} />
                  {j.error && (
                    <Tooltip title={j.error}>
                      <Chip size="small" variant="outlined" color="error" label="!" sx={{ ml: 1 }} />
                    </Tooltip>
                  )}
                </TableCell>
                <TableCell>
                  <Typography variant="caption" sx={{ fontFamily: 'monospace' }}>{summarize(j)}</Typography>
                  {j.counts.errors > 0 && (
                    <Chip size="small" color="error" variant="outlined" label={`err ${j.counts.errors}`} sx={{ ml: 1 }} />
                  )}
                </TableCell>
                <TableCell>{fmt(j.startedAt)}</TableCell>
                <TableCell>{fmt(j.finishedAt)}</TableCell>
              </TableRow>
            ))}
          </TableBody>
        </Table>
      </TableContainer>
    </Box>
  );
};

export default IndexingPage;
