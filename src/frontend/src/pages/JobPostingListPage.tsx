import React from 'react';
import {
  Box, Typography, Button, Paper, Table, TableBody, TableCell,
  TableContainer, TableHead, TableRow, Chip, IconButton, CircularProgress,
  Alert, Dialog, DialogTitle, DialogContent, DialogActions, Stack,
} from '@mui/material';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import AddIcon from '@mui/icons-material/Add';
import EditIcon from '@mui/icons-material/Edit';
import DeleteIcon from '@mui/icons-material/Delete';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import LinkedInIcon from '@mui/icons-material/LinkedIn';
import { jobPostingApi } from '../api/jobPostingApi';
import LinkedInPostDraftDialog from '../components/job-form/LinkedInPostDraftDialog';
import { getCurrentUser } from '../api/auth';
import { JobMetricsChips } from '../components/job-posting/JobMetricsChips';

const statusColor: Record<string, 'success' | 'warning' | 'error' | 'default'> = {
  ACTIVE: 'success',
  PAUSED: 'warning',
  CLOSED: 'error',
  DRAFT: 'default',
};

// 2026-05-06 UX polish — quick-filter chip groups above the listing.
// Filtering is client-side; the API already returns all jobs for the tenant.
const STATUS_OPTIONS = ['ACTIVE', 'PAUSED', 'CLOSED', 'DRAFT'] as const;
const WORK_MODEL_OPTIONS = ['REMOTE', 'HYBRID', 'ONSITE'] as const;
const LEVEL_OPTIONS = ['JUNIOR', 'MID', 'SENIOR', 'STAFF', 'PRINCIPAL'] as const;

// Persists across navigation in the same tab; cleared on logout.
export const JOBS_LIST_FILTERS_STORAGE_KEY = 'jobs-list-filters';

interface FilterState {
  status: string[];
  workModel: string[];
  level: string[];
}

const EMPTY_FILTERS: FilterState = { status: [], workModel: [], level: [] };

function loadFilters(): FilterState {
  try {
    const raw = sessionStorage.getItem(JOBS_LIST_FILTERS_STORAGE_KEY);
    if (!raw) return EMPTY_FILTERS;
    const parsed = JSON.parse(raw) as Partial<FilterState>;
    return {
      status: Array.isArray(parsed.status) ? parsed.status : [],
      workModel: Array.isArray(parsed.workModel) ? parsed.workModel : [],
      level: Array.isArray(parsed.level) ? parsed.level : [],
    };
  } catch {
    return EMPTY_FILTERS;
  }
}

function saveFilters(f: FilterState): void {
  try {
    sessionStorage.setItem(JOBS_LIST_FILTERS_STORAGE_KEY, JSON.stringify(f));
  } catch {
    // sessionStorage unavailable — filters won't persist across navigation.
  }
}

// Case-insensitive equality so legacy free-text values from older jobs
// (e.g. "Remote", "Senior") still match the canonical enum chips.
function eqi(a: string | null | undefined, b: string): boolean {
  return (a ?? '').toString().trim().toUpperCase() === b.toUpperCase();
}

export const JobPostingListPage: React.FC = () => {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { t } = useTranslation('jobs');
  const [deleteId, setDeleteId] = React.useState<number | null>(null);
  // Wave 36 / Spec 034 — LinkedIn post draft dialog state
  const [linkedInJob, setLinkedInJob] = React.useState<{
    id: number;
    title: string;
    url: string;
  } | null>(null);

  const [filters, setFilters] = React.useState<FilterState>(() => loadFilters());

  React.useEffect(() => {
    saveFilters(filters);
  }, [filters]);

  const toggleFilter = (group: keyof FilterState, value: string) => {
    setFilters((prev) => {
      const current = prev[group];
      const next = current.includes(value)
        ? current.filter((v) => v !== value)
        : [...current, value];
      return { ...prev, [group]: next };
    });
  };

  const clearAllFilters = () => setFilters(EMPTY_FILTERS);

  const { data: jobs, isLoading, error } = useQuery({
    queryKey: ['job-postings'],
    queryFn: jobPostingApi.list,
  });

  const { data: currentUser } = useQuery({
    queryKey: ['current-user'],
    queryFn: getCurrentUser,
  });

  const deleteMutation = useMutation({
    mutationFn: (id: number) => jobPostingApi.delete(id),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['job-postings'] });
      setDeleteId(null);
    },
  });

  // AND across groups, OR within a group: a job matches a group if it equals
  // ANY selected value in that group (or the group is empty = no filter).
  const filteredJobs = React.useMemo(() => {
    if (!jobs) return [];
    return jobs.filter((job) => {
      if (filters.status.length && !filters.status.some((s) => eqi(job.status, s))) {
        return false;
      }
      if (
        filters.workModel.length &&
        !filters.workModel.some((wm) => eqi(job.workModel, wm))
      ) {
        return false;
      }
      if (
        filters.level.length &&
        !filters.level.some((lv) => eqi(job.experienceLevel, lv))
      ) {
        return false;
      }
      return true;
    });
  }, [jobs, filters]);

  const totalActive =
    filters.status.length + filters.workModel.length + filters.level.length;

  if (isLoading) {
    return <Box sx={{ display: 'flex', justifyContent: 'center', mt: 8 }}><CircularProgress /></Box>;
  }

  if (error) {
    return <Alert severity="error">Failed to load job postings</Alert>;
  }

  const renderChipGroup = (
    group: keyof FilterState,
    label: string,
    options: readonly string[],
    translateValue: (v: string) => string,
  ) => (
    <Stack direction="row" spacing={1} alignItems="center" flexWrap="wrap" useFlexGap>
      <Typography variant="body2" color="text.secondary" sx={{ mr: 0.5 }}>
        {label}:
      </Typography>
      {options.map((opt) => {
        const active = filters[group].includes(opt);
        return (
          <Chip
            key={opt}
            label={translateValue(opt)}
            size="small"
            color={active ? 'primary' : 'default'}
            variant={active ? 'filled' : 'outlined'}
            onClick={() => toggleFilter(group, opt)}
            data-testid={`filter-${group}-${opt}`}
          />
        );
      })}
    </Stack>
  );

  return (
    <Box>
      <Box sx={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', mb: 3 }}>
        <Typography variant="h4">Job Postings</Typography>
        <Button
          variant="contained"
          startIcon={<AddIcon />}
          onClick={() => navigate('/company/jobs/new')}
        >
          Create Job
        </Button>
      </Box>

      {!jobs?.length ? (
        <Paper sx={{ p: 4, textAlign: 'center' }}>
          <Typography color="text.secondary" sx={{ mb: 2 }}>
            No job postings yet. Create your first one!
          </Typography>
          <Button variant="outlined" startIcon={<AddIcon />} onClick={() => navigate('/company/jobs/new')}>
            Create Job Posting
          </Button>
        </Paper>
      ) : (
        <>
          <Paper
            sx={{ p: 2, mb: 2 }}
            data-testid="jobs-quick-filters"
          >
            <Stack spacing={1}>
              {renderChipGroup('status', t('filters.status'), STATUS_OPTIONS, (v) =>
                t(`filters.statusValues.${v}`)
              )}
              {renderChipGroup('workModel', t('filters.workModel'), WORK_MODEL_OPTIONS, (v) =>
                t(`filters.workModelValues.${v}`)
              )}
              {renderChipGroup('level', t('filters.level'), LEVEL_OPTIONS, (v) =>
                t(`filters.levelValues.${v}`)
              )}
              {totalActive > 0 && (
                <Box>
                  <Button
                    size="small"
                    onClick={clearAllFilters}
                    data-testid="filter-clear-all"
                  >
                    {t('filters.clearAll')}
                  </Button>
                  <Typography
                    variant="caption"
                    color="text.secondary"
                    sx={{ ml: 1 }}
                    data-testid="filter-result-count"
                  >
                    {t('filters.resultCount', {
                      count: filteredJobs.length,
                      total: jobs.length,
                    })}
                  </Typography>
                </Box>
              )}
            </Stack>
          </Paper>

          <TableContainer component={Paper}>
            <Table>
              <TableHead>
                <TableRow>
                  <TableCell>Title</TableCell>
                  <TableCell>Location</TableCell>
                  <TableCell>Level</TableCell>
                  <TableCell>Model</TableCell>
                  <TableCell>Status</TableCell>
                  <TableCell>Engagement</TableCell>
                  <TableCell>Created</TableCell>
                  <TableCell align="right">Actions</TableCell>
                </TableRow>
              </TableHead>
              <TableBody>
                {filteredJobs.length === 0 ? (
                  <TableRow>
                    <TableCell colSpan={8} sx={{ textAlign: 'center', py: 4 }}>
                      <Typography color="text.secondary" data-testid="filter-empty-state">
                        {t('filters.emptyState')}
                      </Typography>
                    </TableCell>
                  </TableRow>
                ) : (
                  filteredJobs.map((job) => (
                    <TableRow key={job.id} hover data-testid={`job-row-${job.id}`}>
                      <TableCell>
                        <Typography fontWeight={500}>{job.title}</Typography>
                      </TableCell>
                      <TableCell>{job.location || '—'}</TableCell>
                      <TableCell>
                        {job.experienceLevel ? (
                          <Chip label={job.experienceLevel} size="small" variant="outlined" />
                        ) : (
                          '—'
                        )}
                      </TableCell>
                      <TableCell>
                        {job.workModel ? (
                          <Chip label={job.workModel} size="small" variant="outlined" />
                        ) : (
                          '—'
                        )}
                      </TableCell>
                      <TableCell>
                        <Chip
                          label={job.status}
                          color={statusColor[job.status] || 'default'}
                          size="small"
                        />
                      </TableCell>
                      <TableCell>
                        <JobMetricsChips jobId={job.id} />
                      </TableCell>
                      <TableCell>{new Date(job.createdAt).toLocaleDateString()}</TableCell>
                      <TableCell align="right">
                        <IconButton
                          size="small"
                          onClick={() => {
                            // 2026-05-09 P2 UX — open published job in a new
                            // tab so admin keeps the list context. Prefer the
                            // canonical /jobs/{companySlug}/{jobSlug} hierarchy
                            // (Wave 30); fall back to the legacy slug-only URL
                            // (LegacyJobRedirect handles 301).
                            const companySlug = (job as any)?.companySlug;
                            const url = companySlug
                              ? `${import.meta.env.BASE_URL}jobs/${companySlug}/${job.slug}`
                              : `${import.meta.env.BASE_URL}jobs/${job.slug}`;
                            window.open(url, '_blank', 'noopener,noreferrer');
                          }}
                          title={t('actions.viewPublicJob')}
                          data-testid={`job-view-public-${job.id}`}
                        >
                          <OpenInNewIcon fontSize="small" />
                        </IconButton>
                        {job.status === 'ACTIVE' && (
                          <IconButton
                            size="small"
                            onClick={() => {
                              const url = `${window.location.origin}${import.meta.env.BASE_URL}jobs/${job.slug}`;
                              setLinkedInJob({ id: job.id, title: job.title, url });
                            }}
                            title="Generate LinkedIn post draft"
                            data-testid={`linkedin-draft-row-${job.id}`}
                          >
                            <LinkedInIcon fontSize="small" />
                          </IconButton>
                        )}
                        <IconButton
                          size="small"
                          onClick={() => navigate(`/company/jobs/${job.id}/edit`)}
                          title="Edit"
                        >
                          <EditIcon fontSize="small" />
                        </IconButton>
                        <IconButton
                          size="small"
                          onClick={() => setDeleteId(job.id)}
                          title="Delete"
                          color="error"
                        >
                          <DeleteIcon fontSize="small" />
                        </IconButton>
                      </TableCell>
                    </TableRow>
                  ))
                )}
              </TableBody>
            </Table>
          </TableContainer>
        </>
      )}

      <Dialog open={deleteId !== null} onClose={() => setDeleteId(null)}>
        <DialogTitle>Delete Job Posting?</DialogTitle>
        <DialogContent>
          <Typography>This will close the job posting and hide it from candidates.</Typography>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setDeleteId(null)}>Cancel</Button>
          <Button
            color="error"
            variant="contained"
            onClick={() => deleteId && deleteMutation.mutate(deleteId)}
            disabled={deleteMutation.isPending}
          >
            {deleteMutation.isPending ? 'Deleting...' : 'Delete'}
          </Button>
        </DialogActions>
      </Dialog>

      {linkedInJob && (
        <LinkedInPostDraftDialog
          open={Boolean(linkedInJob)}
          onClose={() => setLinkedInJob(null)}
          jobId={linkedInJob.id}
          jobTitle={linkedInJob.title}
          jobUrl={linkedInJob.url}
          defaultContactEmail={currentUser?.email ?? ''}
        />
      )}
    </Box>
  );
};
