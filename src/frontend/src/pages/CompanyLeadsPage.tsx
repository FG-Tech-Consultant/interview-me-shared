import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import {
  Box,
  Typography,
  Paper,
  Stack,
  Chip,
  CircularProgress,
  Alert,
  ToggleButton,
  ToggleButtonGroup,
  Drawer,
  IconButton,
  Divider,
  Avatar,
  Link as MuiLink,
  Select,
  MenuItem,
  FormControl,
  InputLabel,
} from '@mui/material';
import EmailIcon from '@mui/icons-material/Email';
import PhoneIcon from '@mui/icons-material/Phone';
import LinkedInIcon from '@mui/icons-material/LinkedIn';
import LinkIcon from '@mui/icons-material/Link';
import CloseIcon from '@mui/icons-material/Close';
import WorkOutlineIcon from '@mui/icons-material/WorkOutline';
import ChatBubbleOutlineIcon from '@mui/icons-material/ChatBubbleOutline';
import SmartToyIcon from '@mui/icons-material/SmartToy';
import PersonIcon from '@mui/icons-material/Person';
import { Link as RouterLink } from 'react-router-dom';
import { leadsApi } from '../api/leadsApi';
import type { ApplicationStatus, Lead } from '../types/lead';

const STATUS_OPTIONS: Array<{ value: ApplicationStatus | 'ALL'; labelKey: string }> = [
  { value: 'ALL', labelKey: 'leads.statusFilter.all' },
  { value: 'SUBMITTED', labelKey: 'leads.statusFilter.submitted' },
  { value: 'UNDER_REVIEW', labelKey: 'leads.statusFilter.underReview' },
  { value: 'SHORTLISTED', labelKey: 'leads.statusFilter.shortlisted' },
  { value: 'REJECTED', labelKey: 'leads.statusFilter.rejected' },
];

function fitColor(score: number | null): 'success' | 'warning' | 'error' | 'default' {
  if (score == null) return 'default';
  if (score >= 75) return 'success';
  if (score >= 50) return 'warning';
  return 'error';
}

function statusColor(status: ApplicationStatus): 'default' | 'primary' | 'success' | 'error' | 'info' {
  switch (status) {
    case 'SHORTLISTED': return 'success';
    case 'UNDER_REVIEW': return 'info';
    case 'REJECTED': return 'error';
    case 'SUBMITTED': return 'primary';
    default: return 'default';
  }
}

function initials(name: string): string {
  return name.split(/\s+/).filter(Boolean).slice(0, 2).map((w) => w[0]).join('').toUpperCase();
}

export default function CompanyLeadsPage() {
  const { t } = useTranslation('company');
  const queryClient = useQueryClient();
  const [statusFilter, setStatusFilter] = useState<ApplicationStatus | 'ALL'>('ALL');
  const [selectedLead, setSelectedLead] = useState<Lead | null>(null);
  const [statusUpdateError, setStatusUpdateError] = useState<string | null>(null);

  const { data: leads, isLoading, error } = useQuery({
    queryKey: ['company-leads', statusFilter],
    queryFn: () => leadsApi.list(statusFilter === 'ALL' ? undefined : statusFilter),
  });

  const transcriptQuery = useQuery({
    queryKey: ['lead-transcript', selectedLead?.id],
    queryFn: () => selectedLead ? leadsApi.getTranscript(selectedLead.id) : Promise.resolve([]),
    enabled: !!selectedLead?.chatSessionToken,
  });

  const statusMutation = useMutation({
    mutationFn: ({ id, status }: { id: number; status: ApplicationStatus }) =>
      leadsApi.updateStatus(id, status),
    onSuccess: (updated) => {
      setStatusUpdateError(null);
      setSelectedLead(updated);
      queryClient.invalidateQueries({ queryKey: ['company-leads'] });
    },
    onError: (err: unknown) => {
      const msg = err instanceof Error ? err.message : t('leads.drawer.updateError');
      setStatusUpdateError(msg);
    },
  });

  const STATUS_VALUES: ApplicationStatus[] = [
    'SUBMITTED', 'UNDER_REVIEW', 'SHORTLISTED', 'REJECTED',
  ];

  if (isLoading) {
    return (
      <Box sx={{ display: 'flex', justifyContent: 'center', mt: 8 }}>
        <CircularProgress />
      </Box>
    );
  }

  if (error) {
    return <Alert severity="error">{t('leads.loadError')}</Alert>;
  }

  return (
    <Box>
      <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 2 }}>
        <Typography variant="h4">{t('leads.title')}</Typography>
        <Typography variant="body2" color="text.secondary" data-testid="company-leads-count">
          {t('leads.count', { count: leads?.length ?? 0 })}
        </Typography>
      </Stack>

      <ToggleButtonGroup
        value={statusFilter}
        exclusive
        size="small"
        onChange={(_, val) => { if (val) setStatusFilter(val); }}
        sx={{ mb: 3, flexWrap: 'wrap' }}
        data-testid="company-leads-filter"
      >
        {STATUS_OPTIONS.map((opt) => (
          <ToggleButton key={opt.value} value={opt.value} data-testid={`company-leads-filter-${opt.value.toLowerCase()}`}>
            {t(opt.labelKey)}
          </ToggleButton>
        ))}
      </ToggleButtonGroup>

      {!leads || leads.length === 0 ? (
        <Paper sx={{ p: 4, textAlign: 'center' }}>
          <Typography color="text.secondary">{t('leads.empty')}</Typography>
        </Paper>
      ) : (
        <Stack spacing={1.5}>
          {leads.map((l) => (
            <Paper
              key={l.id}
              elevation={1}
              sx={{
                p: 2,
                cursor: 'pointer',
                transition: 'box-shadow 0.15s, transform 0.15s',
                '&:hover': { boxShadow: 4, transform: 'translateY(-1px)' },
                borderLeft: '4px solid',
                borderLeftColor: l.fitScore != null && l.fitScore >= 75 ? 'success.main'
                  : l.fitScore != null && l.fitScore >= 50 ? 'warning.main'
                  : 'divider',
              }}
              onClick={() => setSelectedLead(l)}
              data-testid={`company-lead-card-${l.id}`}
            >
              <Stack direction={{ xs: 'column', sm: 'row' }} spacing={2} alignItems={{ xs: 'flex-start', sm: 'center' }}>
                <Avatar sx={{ bgcolor: 'primary.light' }}>{initials(l.candidateName)}</Avatar>
                <Box sx={{ flex: 1, minWidth: 0 }}>
                  <Stack direction="row" alignItems="center" spacing={1} flexWrap="wrap" useFlexGap>
                    <Typography variant="subtitle1" fontWeight={600} noWrap>{l.candidateName}</Typography>
                    {l.fitScore != null && (
                      <Chip
                        label={`${l.fitScore}% fit`}
                        size="small"
                        color={fitColor(l.fitScore)}
                        data-testid={`company-lead-fit-${l.id}`}
                      />
                    )}
                    <Chip label={t(`leads.status.${l.status}`)} size="small" color={statusColor(l.status)} variant="outlined" />
                    <Chip label={t(`leads.source.${l.source}`)} size="small" variant="outlined" />
                  </Stack>
                  <Stack direction="row" spacing={2} flexWrap="wrap" useFlexGap sx={{ mt: 0.5, color: 'text.secondary' }}>
                    {l.jobSlug && l.jobTitle && (
                      <Stack direction="row" alignItems="center" spacing={0.5}>
                        <WorkOutlineIcon fontSize="small" />
                        <MuiLink component={RouterLink} to={`/jobs/${l.jobSlug}`} target="_blank" underline="hover">
                          <Typography variant="body2">{l.jobTitle}</Typography>
                        </MuiLink>
                      </Stack>
                    )}
                    <Stack direction="row" alignItems="center" spacing={0.5}>
                      <EmailIcon fontSize="small" />
                      <Typography variant="body2">{l.candidateEmail}</Typography>
                    </Stack>
                    {l.phone && (
                      <Stack direction="row" alignItems="center" spacing={0.5}>
                        <PhoneIcon fontSize="small" />
                        <Typography variant="body2">{l.phone}</Typography>
                      </Stack>
                    )}
                  </Stack>
                </Box>
                <Typography variant="caption" color="text.disabled">
                  {new Date(l.createdAt).toLocaleDateString()}
                </Typography>
              </Stack>
            </Paper>
          ))}
        </Stack>
      )}

      <Drawer
        anchor="right"
        open={!!selectedLead}
        onClose={() => setSelectedLead(null)}
        PaperProps={{ sx: { width: { xs: '100%', sm: 480 } } }}
        data-testid="company-lead-drawer"
      >
        {selectedLead && (
          <Box sx={{ p: 3 }}>
            <Stack direction="row" justifyContent="space-between" alignItems="center" sx={{ mb: 2 }}>
              <Typography variant="h6" fontWeight={600}>{t('leads.drawer.title')}</Typography>
              <IconButton onClick={() => setSelectedLead(null)} size="small">
                <CloseIcon />
              </IconButton>
            </Stack>

            <Stack direction="row" spacing={2} alignItems="center" sx={{ mb: 2 }}>
              <Avatar sx={{ bgcolor: 'primary.light', width: 56, height: 56, fontSize: '1.25rem' }}>
                {initials(selectedLead.candidateName)}
              </Avatar>
              <Box>
                <Typography variant="h6" fontWeight={600}>{selectedLead.candidateName}</Typography>
                {selectedLead.fitScore != null && (
                  <Chip label={`${selectedLead.fitScore}% fit`} color={fitColor(selectedLead.fitScore)} size="small" sx={{ mt: 0.5 }} />
                )}
              </Box>
            </Stack>

            <Box sx={{ mb: 2 }}>
              <FormControl fullWidth size="small" data-testid="lead-drawer-status-control">
                <InputLabel>{t('leads.drawer.statusLabel')}</InputLabel>
                <Select
                  value={selectedLead.status}
                  label={t('leads.drawer.statusLabel')}
                  disabled={statusMutation.isPending}
                  onChange={(e) => {
                    const next = e.target.value as ApplicationStatus;
                    if (next !== selectedLead.status) {
                      statusMutation.mutate({ id: selectedLead.id, status: next });
                    }
                  }}
                  data-testid="lead-drawer-status-select"
                >
                  {STATUS_VALUES.map((s) => (
                    <MenuItem key={s} value={s} data-testid={`lead-drawer-status-option-${s.toLowerCase()}`}>
                      {t(`leads.status.${s}`)}
                    </MenuItem>
                  ))}
                </Select>
              </FormControl>
              {statusUpdateError && (
                <Alert severity="error" sx={{ mt: 1 }} data-testid="lead-drawer-status-error">
                  {statusUpdateError}
                </Alert>
              )}
            </Box>

            <Stack spacing={1.5} sx={{ mb: 3 }}>
              <Stack direction="row" alignItems="center" spacing={1}>
                <EmailIcon fontSize="small" color="action" />
                <MuiLink href={`mailto:${selectedLead.candidateEmail}`} underline="hover">
                  <Typography variant="body2">{selectedLead.candidateEmail}</Typography>
                </MuiLink>
              </Stack>
              {selectedLead.phone && (
                <Stack direction="row" alignItems="center" spacing={1}>
                  <PhoneIcon fontSize="small" color="action" />
                  <Typography variant="body2">{selectedLead.phone}</Typography>
                </Stack>
              )}
              {selectedLead.linkedin && (
                <Stack direction="row" alignItems="center" spacing={1}>
                  <LinkedInIcon fontSize="small" color="action" />
                  <MuiLink href={selectedLead.linkedin} target="_blank" rel="noopener noreferrer" underline="hover">
                    <Typography variant="body2">{selectedLead.linkedin}</Typography>
                  </MuiLink>
                </Stack>
              )}
              {selectedLead.otherLinks?.map((link, i) => (
                <Stack key={i} direction="row" alignItems="center" spacing={1}>
                  <LinkIcon fontSize="small" color="action" />
                  <MuiLink href={link} target="_blank" rel="noopener noreferrer" underline="hover">
                    <Typography variant="body2">{link}</Typography>
                  </MuiLink>
                </Stack>
              ))}
            </Stack>

            {selectedLead.jobTitle && (
              <>
                <Divider sx={{ my: 2 }} />
                <Typography variant="overline" color="text.secondary">{t('leads.drawer.appliedTo')}</Typography>
                <MuiLink
                  component={RouterLink}
                  to={`/jobs/${selectedLead.jobSlug}`}
                  target="_blank"
                  underline="hover"
                  sx={{ display: 'block', mb: 1 }}
                >
                  <Typography variant="body1" fontWeight={500}>{selectedLead.jobTitle}</Typography>
                </MuiLink>
              </>
            )}

            {(selectedLead.matchedSkills && selectedLead.matchedSkills.length > 0) && (
              <>
                <Divider sx={{ my: 2 }} />
                <Typography variant="overline" color="success.main">{t('leads.drawer.matchedSkills')}</Typography>
                <Stack direction="row" flexWrap="wrap" gap={0.5} sx={{ mt: 0.5 }}>
                  {selectedLead.matchedSkills.map((s) => (
                    <Chip key={s} label={s} size="small" color="success" variant="outlined" />
                  ))}
                </Stack>
              </>
            )}

            {(selectedLead.gapSkills && selectedLead.gapSkills.length > 0) && (
              <>
                <Typography variant="overline" color="warning.main" sx={{ mt: 2, display: 'block' }}>
                  {t('leads.drawer.gapSkills')}
                </Typography>
                <Stack direction="row" flexWrap="wrap" gap={0.5} sx={{ mt: 0.5 }}>
                  {selectedLead.gapSkills.map((s) => (
                    <Chip key={s} label={s} size="small" color="warning" variant="outlined" />
                  ))}
                </Stack>
              </>
            )}

            {selectedLead.notes && (
              <>
                <Divider sx={{ my: 2 }} />
                <Typography variant="overline" color="text.secondary">{t('leads.drawer.notes')}</Typography>
                <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap', mt: 0.5 }}>
                  {selectedLead.notes}
                </Typography>
              </>
            )}

            {selectedLead.chatSessionToken && (
              <>
                <Divider sx={{ my: 2 }} />
                <Stack direction="row" alignItems="center" spacing={1} sx={{ mb: 1.5 }}>
                  <ChatBubbleOutlineIcon fontSize="small" color="action" />
                  <Typography variant="overline" color="text.secondary">
                    {t('leads.drawer.transcriptTitle')}
                  </Typography>
                </Stack>
                {transcriptQuery.isLoading ? (
                  <Box sx={{ display: 'flex', justifyContent: 'center', py: 2 }}>
                    <CircularProgress size={20} />
                  </Box>
                ) : transcriptQuery.error ? (
                  <Alert severity="warning" data-testid="lead-drawer-transcript-error">
                    {t('leads.drawer.transcriptError')}
                  </Alert>
                ) : !transcriptQuery.data || transcriptQuery.data.length === 0 ? (
                  <Typography variant="body2" color="text.secondary" data-testid="lead-drawer-transcript-empty">
                    {t('leads.drawer.transcriptEmpty')}
                  </Typography>
                ) : (
                  <Box
                    sx={{
                      bgcolor: 'grey.50',
                      border: '1px solid',
                      borderColor: 'divider',
                      borderRadius: 1,
                      p: 1.5,
                      maxHeight: 320,
                      overflowY: 'auto',
                    }}
                    data-testid="lead-drawer-transcript"
                  >
                    {transcriptQuery.data.map((m) => (
                      <Stack
                        key={m.id}
                        direction={m.role === 'USER' ? 'row-reverse' : 'row'}
                        spacing={1}
                        sx={{ mb: 1.25, alignItems: 'flex-start' }}
                      >
                        <Box
                          sx={{
                            width: 22,
                            height: 22,
                            borderRadius: '50%',
                            bgcolor: m.role === 'USER' ? 'primary.main' : 'grey.300',
                            color: m.role === 'USER' ? 'primary.contrastText' : 'text.primary',
                            display: 'flex',
                            alignItems: 'center',
                            justifyContent: 'center',
                            flexShrink: 0,
                          }}
                        >
                          {m.role === 'USER' ? <PersonIcon sx={{ fontSize: 12 }} /> : <SmartToyIcon sx={{ fontSize: 12 }} />}
                        </Box>
                        <Paper
                          elevation={0}
                          sx={{
                            p: 1,
                            maxWidth: '78%',
                            bgcolor: m.role === 'USER' ? 'primary.light' : 'background.paper',
                            color: m.role === 'USER' ? 'primary.contrastText' : 'text.primary',
                            border: m.role !== 'USER' ? '1px solid' : 'none',
                            borderColor: 'divider',
                          }}
                        >
                          <Typography variant="caption" sx={{ whiteSpace: 'pre-wrap' }}>{m.content}</Typography>
                        </Paper>
                      </Stack>
                    ))}
                  </Box>
                )}
                <Typography variant="caption" color="text.disabled" sx={{ display: 'block', mt: 1 }}>
                  {t('leads.drawer.chatSession', { token: selectedLead.chatSessionToken.slice(0, 8) })}
                </Typography>
              </>
            )}
          </Box>
        )}
      </Drawer>
    </Box>
  );
}
