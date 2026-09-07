// Wave 33 / Spec 030 — Admin list page for hiring managers.
//
// COMPANY_ADMIN-only route at `/admin/hiring-managers`. Renders a table
// of HMs in the current tenant with edit / delete / view-public actions
// plus an "Add hiring manager" CTA that routes to the create form.
//
// All strings via the `hiringManager` i18n namespace. All internal links
// use `import.meta.env.BASE_URL` prefix (subpath rule).
import React from 'react';
import {
  Alert, Avatar, Box, Button, Chip, CircularProgress, Dialog, DialogActions,
  DialogContent, DialogContentText, DialogTitle, IconButton, Paper, Stack,
  Table, TableBody, TableCell, TableContainer, TableHead, TableRow,
  Typography, Tooltip,
} from '@mui/material';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import AddIcon from '@mui/icons-material/Add';
import EditIcon from '@mui/icons-material/Edit';
import DeleteIcon from '@mui/icons-material/Delete';
import OpenInNewIcon from '@mui/icons-material/OpenInNew';
import { useSnackbar } from 'notistack';
import { hiringManagerApi } from '../../api/hiringManagerApi';
import { companyApi } from '../../api/companyApi';
import type { HiringManager } from '../../types/hiringManager';

const HiringManagersPage: React.FC = () => {
  const { t } = useTranslation('hiringManager');
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { enqueueSnackbar } = useSnackbar();
  const base = import.meta.env.BASE_URL;

  const [pendingDelete, setPendingDelete] = React.useState<HiringManager | null>(null);

  const { data: hms = [], isLoading, error } = useQuery({
    queryKey: ['hiring-managers', 'list'],
    queryFn: hiringManagerApi.list,
  });

  // Need company.slug for the public-profile link.
  const { data: companyProfile } = useQuery({
    queryKey: ['company-profile-for-hm'],
    queryFn: companyApi.getProfile,
  });

  const deleteMutation = useMutation({
    mutationFn: (id: number) => hiringManagerApi.delete(id),
    onSuccess: () => {
      enqueueSnackbar(t('form.deleted'), { variant: 'success' });
      queryClient.invalidateQueries({ queryKey: ['hiring-managers', 'list'] });
      setPendingDelete(null);
    },
  });

  if (isLoading) {
    return <Box sx={{ display: 'flex', justifyContent: 'center', mt: 8 }}><CircularProgress /></Box>;
  }
  if (error) {
    return <Alert severity="error">{(error as Error).message}</Alert>;
  }

  return (
    <Box>
      <Stack direction={{ xs: 'column', sm: 'row' }} alignItems={{ sm: 'center' }} justifyContent="space-between" sx={{ mb: 2 }} spacing={2}>
        <Box>
          <Typography variant="h4">{t('list.title')}</Typography>
          <Typography variant="body2" color="text.secondary" sx={{ mt: 0.5 }}>
            {t('list.subtitle')}
          </Typography>
        </Box>
        <Button
          variant="contained"
          startIcon={<AddIcon />}
          onClick={() => navigate(`${base}admin/hiring-managers/new`.replace('//', '/'))}
          data-testid="hm-add-cta"
        >
          {t('list.addCta')}
        </Button>
      </Stack>

      {hms.length === 0 ? (
        <Paper sx={{ p: 4, textAlign: 'center' }}>
          <Typography color="text.secondary">{t('list.empty')}</Typography>
        </Paper>
      ) : (
        <TableContainer component={Paper}>
          <Table data-testid="hm-list-table">
            <TableHead>
              <TableRow>
                <TableCell>{t('list.columns.name')}</TableCell>
                <TableCell>{t('list.columns.role')}</TableCell>
                <TableCell>{t('list.columns.acceptsDm')}</TableCell>
                <TableCell align="right">{t('list.columns.actions')}</TableCell>
              </TableRow>
            </TableHead>
            <TableBody>
              {hms.map((hm) => (
                <TableRow key={hm.id} data-testid={`hm-row-${hm.slug}`}>
                  <TableCell>
                    <Stack direction="row" spacing={1} alignItems="center">
                      <Avatar src={hm.photoUrl ?? undefined} sx={{ width: 32, height: 32 }}>
                        {hm.name[0]}
                      </Avatar>
                      <Box>
                        <Typography variant="body2">{hm.name}</Typography>
                        <Typography variant="caption" color="text.secondary">/m/.../{hm.slug}</Typography>
                      </Box>
                    </Stack>
                  </TableCell>
                  <TableCell>{hm.role ?? '—'}</TableCell>
                  <TableCell>
                    {hm.acceptsDirectMessages
                      ? <Chip label="ON" color="success" size="small" />
                      : <Chip label="OFF" size="small" />}
                  </TableCell>
                  <TableCell align="right">
                    <Tooltip title={t('list.actions.viewPublic')}>
                      <span>
                        <IconButton
                          size="small"
                          disabled={!companyProfile?.slug}
                          onClick={() => companyProfile?.slug && window.open(
                            `${base}m/${companyProfile.slug}/${hm.slug}`.replace('//', '/'),
                            '_blank',
                          )}
                        >
                          <OpenInNewIcon fontSize="small" />
                        </IconButton>
                      </span>
                    </Tooltip>
                    <Tooltip title={t('list.actions.edit')}>
                      <IconButton
                        size="small"
                        onClick={() => navigate(`${base}admin/hiring-managers/${hm.id}/edit`.replace('//', '/'))}
                        data-testid={`hm-edit-${hm.slug}`}
                      >
                        <EditIcon fontSize="small" />
                      </IconButton>
                    </Tooltip>
                    <Tooltip title={t('list.actions.delete')}>
                      <IconButton
                        size="small"
                        color="error"
                        onClick={() => setPendingDelete(hm)}
                        data-testid={`hm-delete-${hm.slug}`}
                      >
                        <DeleteIcon fontSize="small" />
                      </IconButton>
                    </Tooltip>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        </TableContainer>
      )}

      <Dialog open={Boolean(pendingDelete)} onClose={() => setPendingDelete(null)}>
        <DialogTitle>{t('list.actions.delete')}</DialogTitle>
        <DialogContent>
          <DialogContentText>{t('form.deleteConfirm')}</DialogContentText>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setPendingDelete(null)}>{t('form.cancel')}</Button>
          <Button
            color="error"
            variant="contained"
            disabled={deleteMutation.isPending}
            onClick={() => pendingDelete && deleteMutation.mutate(pendingDelete.id)}
            data-testid="hm-delete-confirm"
          >
            {t('list.actions.delete')}
          </Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
};

export default HiringManagersPage;
