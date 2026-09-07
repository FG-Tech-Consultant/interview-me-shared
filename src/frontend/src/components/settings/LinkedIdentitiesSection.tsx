import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useQuery, useMutation, useQueryClient } from '@tanstack/react-query';
import {
  Paper,
  Typography,
  Box,
  Button,
  CircularProgress,
  Alert,
  Tooltip,
} from '@mui/material';
import { identitiesApi, LinkedIdentity } from '../../api/identitiesApi';

/**
 * Wave 26 (spec 018-google-oauth-signin) — Settings → Account → Linked Identities.
 *
 * <p>Renders the current user's federated identities (v1: Google only).
 * Linking is a full-page navigation to Spring Security's OIDC initiation
 * endpoint; unlinking is a JSON DELETE that requires a local password to be
 * set (otherwise the user would be locked out).
 */
export default function LinkedIdentitiesSection({ hasPassword }: { hasPassword: boolean }) {
  const { t } = useTranslation('settings');
  const queryClient = useQueryClient();
  const [unlinkSuccess, setUnlinkSuccess] = useState(false);
  const [unlinkError, setUnlinkError] = useState<string | null>(null);

  const { data, isLoading } = useQuery<LinkedIdentity[]>({
    queryKey: ['identities', 'me'],
    queryFn: identitiesApi.list,
    retry: false,
  });

  const unlinkMutation = useMutation({
    mutationFn: identitiesApi.unlinkGoogle,
    onSuccess: () => {
      setUnlinkSuccess(true);
      setUnlinkError(null);
      queryClient.invalidateQueries({ queryKey: ['identities', 'me'] });
    },
    onError: () => {
      setUnlinkError(t('account.linkedIdentities.google.unlinkError'));
      setUnlinkSuccess(false);
    },
  });

  const google = data?.find((i) => i.provider === 'google');
  const linked = google?.linked ?? false;
  const base = import.meta.env.BASE_URL;
  const linkHref = `${base}oauth2/authorization/google`;
  const canUnlink = linked && hasPassword;
  const unlinkBlockedReason = !hasPassword
    ? t('account.linkedIdentities.google.unlinkBlockedNoPassword')
    : '';

  return (
    <Paper sx={{ p: 3, mb: 3 }} data-testid="linked-identities-section">
      <Typography variant="h6" gutterBottom>
        {t('account.linkedIdentities.title')}
      </Typography>
      <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
        {t('account.linkedIdentities.description')}
      </Typography>

      {unlinkSuccess && (
        <Alert severity="success" sx={{ mb: 2 }} onClose={() => setUnlinkSuccess(false)}>
          {t('account.linkedIdentities.google.unlinkSuccess')}
        </Alert>
      )}
      {unlinkError && (
        <Alert severity="error" sx={{ mb: 2 }} onClose={() => setUnlinkError(null)}>
          {unlinkError}
        </Alert>
      )}

      {isLoading ? (
        <Box sx={{ display: 'flex', justifyContent: 'center', py: 2 }}>
          <CircularProgress size={20} />
        </Box>
      ) : (
        <Box
          sx={{
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'space-between',
            gap: 2,
          }}
          data-testid="linked-identity-google"
        >
          <Box sx={{ display: 'flex', alignItems: 'center', gap: 2 }}>
            <Box
              component="img"
              src={`${base}google-g.svg`}
              alt=""
              sx={{ width: 24, height: 24 }}
            />
            <Box>
              <Typography variant="body1" fontWeight={500}>
                {t('account.linkedIdentities.google.label')}
              </Typography>
              <Typography variant="body2" color="text.secondary">
                {linked
                  ? t('account.linkedIdentities.google.linkedAs', {
                      email: google?.subjectMasked ?? '',
                    })
                  : t('account.linkedIdentities.google.notLinked')}
              </Typography>
            </Box>
          </Box>
          {linked ? (
            <Tooltip title={canUnlink ? '' : unlinkBlockedReason} arrow>
              <span>
                <Button
                  variant="outlined"
                  color="warning"
                  onClick={() => unlinkMutation.mutate()}
                  disabled={!canUnlink || unlinkMutation.isPending}
                  data-testid="unlink-google-button"
                >
                  {t('account.linkedIdentities.google.unlinkButton')}
                </Button>
              </span>
            </Tooltip>
          ) : (
            <Button
              component="a"
              href={linkHref}
              variant="contained"
              data-testid="link-google-button"
            >
              {t('account.linkedIdentities.google.linkButton')}
            </Button>
          )}
        </Box>
      )}
    </Paper>
  );
}
