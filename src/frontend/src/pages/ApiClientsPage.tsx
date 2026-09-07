import { useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  Box,
  Button,
  Checkbox,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  FormControlLabel,
  FormGroup,
  IconButton,
  Paper,
  Stack,
  Table,
  TableBody,
  TableCell,
  TableHead,
  TableRow,
  TextField,
  Typography,
} from '@mui/material';
import ContentCopyIcon from '@mui/icons-material/ContentCopy';
import DeleteIcon from '@mui/icons-material/Delete';
import VpnKeyIcon from '@mui/icons-material/VpnKey';
import { ApiClientCreated, createApiClient, listApiClients, revokeApiClient } from '../api/apiClients';
import { getCurrentUser } from '../api/auth';

// Backend authoritatively rejects scopes the user's role cannot grant
// (USER → cannot grant tenant-scoped scopes; only profile:* on their own
// account). We mirror that on the UI to keep the surface honest — showing
// jobs:write to a USER and then 403'ing on submit confuses people.
const ALL_SCOPES = [
  'profile:read',
  'profile:write',
  'jobs:read',
  'jobs:write',
  'applications:read',
  'applications:write',
  'candidates:search',
  'candidates:read',
  'audit:read',
];

const USER_ALLOWED_SCOPES = ['profile:read', 'profile:write'];

function scopesForRole(role: string | undefined): string[] {
  if (role === 'COMPANY_ADMIN' || role === 'ADMIN') {
    return ALL_SCOPES;
  }
  return USER_ALLOWED_SCOPES;
}

export function ApiClientsPage() {
  const { t } = useTranslation('oauth2');
  const queryClient = useQueryClient();
  const [open, setOpen] = useState(false);
  const [name, setName] = useState('');
  const [scopes, setScopes] = useState<string[]>(['profile:read']);
  const [created, setCreated] = useState<ApiClientCreated | null>(null);

  const { data: currentUser } = useQuery({
    queryKey: ['currentUser'],
    queryFn: getCurrentUser,
    staleTime: 5 * 60 * 1000,
  });

  const visibleScopes = useMemo(() => scopesForRole(currentUser?.role), [currentUser?.role]);

  const clientsQuery = useQuery({
    queryKey: ['apiClients'],
    queryFn: listApiClients,
  });

  const createMutation = useMutation({
    mutationFn: createApiClient,
    onSuccess: (response) => {
      setCreated(response);
      setOpen(false);
      setName('');
      setScopes(['profile:read']);
      queryClient.invalidateQueries({ queryKey: ['apiClients'] });
    },
  });

  const revokeMutation = useMutation({
    mutationFn: revokeApiClient,
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['apiClients'] }),
  });

  const toggleScope = (scope: string) => {
    setScopes((current) =>
      current.includes(scope) ? current.filter((item) => item !== scope) : [...current, scope]
    );
  };

  const handleCreate = () => {
    // Defense in depth — never POST a scope the role can't grant. Even if
    // a bug toggled a hidden checkbox, the submit drops disallowed scopes.
    const sanitized = scopes.filter((scope) => visibleScopes.includes(scope));
    createMutation.mutate({ name: name.trim(), scopes: sanitized });
  };

  return (
    <Box sx={{ p: 3, maxWidth: 1180, mx: 'auto' }}>
      <Stack direction="row" alignItems="center" justifyContent="space-between" spacing={2} sx={{ mb: 3 }}>
        <Box>
          <Typography variant="h4" component="h1">
            {t('title')}
          </Typography>
          <Typography color="text.secondary">{t('subtitle')}</Typography>
        </Box>
        <Button
          variant="contained"
          startIcon={<VpnKeyIcon />}
          onClick={() => setOpen(true)}
          data-testid="create-api-client-button"
        >
          {t('create')}
        </Button>
      </Stack>

      {created && (
        <Alert
          severity="warning"
          sx={{ mb: 3 }}
          action={
            <IconButton
              color="inherit"
              size="small"
              onClick={() => navigator.clipboard.writeText(created.clientSecret)}
              data-testid="copy-client-secret-button"
            >
              <ContentCopyIcon fontSize="small" />
            </IconButton>
          }
          data-testid="client-secret-alert"
        >
          <Typography fontWeight={600}>{t('secretTitle')}</Typography>
          <Typography component="code" sx={{ wordBreak: 'break-all' }}>
            {created.clientSecret}
          </Typography>
        </Alert>
      )}

      <Paper variant="outlined">
        <Table>
          <TableHead>
            <TableRow>
              <TableCell>{t('name')}</TableCell>
              <TableCell>{t('clientId')}</TableCell>
              <TableCell>{t('scopes')}</TableCell>
              <TableCell>{t('status')}</TableCell>
              <TableCell align="right">{t('actions')}</TableCell>
            </TableRow>
          </TableHead>
          <TableBody>
            {clientsQuery.data?.map((client) => (
              <TableRow key={client.id} data-testid="api-client-row">
                <TableCell>{client.name}</TableCell>
                <TableCell>
                  <Typography component="code" sx={{ wordBreak: 'break-all' }}>
                    {client.clientId}
                  </Typography>
                </TableCell>
                <TableCell>{client.scopes.join(', ')}</TableCell>
                <TableCell>{client.revokedAt ? t('revoked') : t('active')}</TableCell>
                <TableCell align="right">
                  <IconButton
                    aria-label={t('revoke')}
                    disabled={Boolean(client.revokedAt) || revokeMutation.isPending}
                    onClick={() => revokeMutation.mutate(client.id)}
                    data-testid="revoke-api-client-button"
                  >
                    <DeleteIcon />
                  </IconButton>
                </TableCell>
              </TableRow>
            ))}
            {clientsQuery.data?.length === 0 && (
              <TableRow>
                <TableCell colSpan={5}>
                  <Typography color="text.secondary">{t('empty')}</Typography>
                </TableCell>
              </TableRow>
            )}
          </TableBody>
        </Table>
      </Paper>

      <Dialog open={open} onClose={() => setOpen(false)} fullWidth maxWidth="sm">
        <DialogTitle>{t('dialogTitle')}</DialogTitle>
        <DialogContent>
          <Stack spacing={2} sx={{ mt: 1 }}>
            <TextField
              label={t('name')}
              value={name}
              onChange={(event) => setName(event.target.value)}
              inputProps={{ 'data-testid': 'api-client-name-input' }}
              fullWidth
            />
            {currentUser?.role && currentUser.role !== 'COMPANY_ADMIN' && currentUser.role !== 'ADMIN' && (
              <Alert severity="info" data-testid="user-scopes-restricted-alert">
                {t('userScopesNote')}
              </Alert>
            )}
            <FormGroup>
              {visibleScopes.map((scope) => (
                <FormControlLabel
                  key={scope}
                  control={
                    <Checkbox
                      checked={scopes.includes(scope)}
                      onChange={() => toggleScope(scope)}
                      data-testid={`scope-${scope}`}
                    />
                  }
                  label={scope}
                />
              ))}
            </FormGroup>
            {createMutation.isError && <Alert severity="error">{t('createError')}</Alert>}
          </Stack>
        </DialogContent>
        <DialogActions>
          <Button onClick={() => setOpen(false)}>{t('cancel')}</Button>
          <Button
            variant="contained"
            onClick={handleCreate}
            disabled={!name.trim() || scopes.length === 0 || createMutation.isPending}
            data-testid="confirm-create-api-client-button"
          >
            {t('create')}
          </Button>
        </DialogActions>
      </Dialog>
    </Box>
  );
}
