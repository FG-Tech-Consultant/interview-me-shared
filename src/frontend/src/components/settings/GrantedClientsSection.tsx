import { useTranslation } from 'react-i18next';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Box,
  CircularProgress,
  IconButton,
  List,
  ListItem,
  ListItemSecondaryAction,
  ListItemText,
  Paper,
  Typography,
  Chip,
  Stack,
  Alert,
} from '@mui/material';
import DeleteIcon from '@mui/icons-material/Delete';
import { grantedClientsApi, GrantedClient } from '../../api/oauth2Api';
import { useState } from 'react';

export default function GrantedClientsSection() {
  const { t } = useTranslation('oauth2');
  const queryClient = useQueryClient();
  const [revokeError, setRevokeError] = useState<string | null>(null);

  const { data, isLoading } = useQuery<GrantedClient[]>({
    queryKey: ['grantedClients'],
    queryFn: grantedClientsApi.list,
  });

  const revokeMutation = useMutation({
    mutationFn: grantedClientsApi.revoke,
    onSuccess: () => {
      setRevokeError(null);
      queryClient.invalidateQueries({ queryKey: ['grantedClients'] });
    },
    onError: () => setRevokeError(t('grantedClients.revokeError')),
  });

  return (
    <Paper sx={{ p: 3, mt: 3 }}>
      <Typography variant="h6" gutterBottom>
        {t('grantedClients.title')}
      </Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        {t('grantedClients.subtitle')}
      </Typography>

      {revokeError && (
        <Alert severity="error" sx={{ mb: 2 }} onClose={() => setRevokeError(null)}>
          {revokeError}
        </Alert>
      )}

      {isLoading ? (
        <Box sx={{ display: 'flex', justifyContent: 'center', py: 2 }}>
          <CircularProgress size={24} />
        </Box>
      ) : !data || data.length === 0 ? (
        <Typography variant="body2" color="text.secondary" data-testid="granted-clients-empty-state">
          {t('grantedClients.empty')}
        </Typography>
      ) : (
        <List disablePadding>
          {data.map((client) => (
            <ListItem
              key={client.clientId}
              divider
              data-testid="granted-client-row"
              alignItems="flex-start"
            >
              <ListItemText
                primary={client.clientName}
                secondaryTypographyProps={{ component: 'div' }}
                secondary={
                  <Stack spacing={0.5} sx={{ mt: 0.5 }}>
                    <Stack direction="row" spacing={1} flexWrap="wrap">
                      {client.scopes.map((s) => (
                        <Chip key={s} label={s} size="small" variant="outlined" />
                      ))}
                    </Stack>
                    <Typography variant="caption" color="text.secondary">
                      {t('grantedClients.grantedAt', {
                        date: new Date(client.grantedAt).toLocaleDateString(),
                      })}
                    </Typography>
                  </Stack>
                }
              />
              <ListItemSecondaryAction>
                <IconButton
                  edge="end"
                  size="small"
                  color="error"
                  onClick={() => revokeMutation.mutate(client.clientId)}
                  disabled={revokeMutation.isPending}
                  data-testid={`granted-client-revoke-${client.clientId}`}
                  aria-label={t('grantedClients.revoke')}
                >
                  <DeleteIcon />
                </IconButton>
              </ListItemSecondaryAction>
            </ListItem>
          ))}
        </List>
      )}
    </Paper>
  );
}
