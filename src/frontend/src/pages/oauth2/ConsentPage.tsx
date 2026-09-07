import { useEffect, useState } from 'react';
import { useSearchParams, useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import {
  Button,
  Checkbox,
  CircularProgress,
  Container,
  FormControlLabel,
  List,
  ListItem,
  ListItemText,
  Paper,
  Stack,
  Typography,
  Alert,
} from '@mui/material';
import { oauth2Api, ConsentContext } from '../../api/oauth2Api';

export default function ConsentPage() {
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const { t } = useTranslation('oauth2');
  const authorizeId = params.get('authorize_id');

  const [ctx, setCtx] = useState<ConsentContext | null>(null);
  const [loading, setLoading] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [remember, setRemember] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!authorizeId) {
      setError(t('consent.error'));
      setLoading(false);
      return;
    }
    let cancelled = false;
    oauth2Api
      .getConsentContext(authorizeId)
      .then((data) => {
        if (!cancelled) {
          setCtx(data);
          setLoading(false);
        }
      })
      .catch(() => {
        if (!cancelled) {
          if (!localStorage.getItem('token')) {
            const returnTo = `/oauth2/consent?authorize_id=${encodeURIComponent(authorizeId)}`;
            navigate(`/login?return_to=${encodeURIComponent(returnTo)}`);
            return;
          }
          setError(t('consent.error'));
          setLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [authorizeId, navigate, t]);

  const handleApprove = async () => {
    if (!authorizeId) return;
    setSubmitting(true);
    try {
      const { redirect } = await oauth2Api.approve(authorizeId, remember);
      window.location.assign(redirect);
    } catch {
      setSubmitting(false);
      setError(t('consent.error'));
    }
  };

  const handleDeny = async () => {
    if (!authorizeId) return;
    setSubmitting(true);
    try {
      const { redirect } = await oauth2Api.deny(authorizeId);
      window.location.assign(redirect);
    } catch {
      setSubmitting(false);
      setError(t('consent.error'));
    }
  };

  if (loading) {
    return (
      <Container maxWidth="sm" sx={{ mt: 6, textAlign: 'center' }}>
        <CircularProgress />
        <Typography variant="body2" sx={{ mt: 2 }}>
          {t('consent.loading')}
        </Typography>
      </Container>
    );
  }

  if (error || !ctx) {
    return (
      <Container maxWidth="sm" sx={{ mt: 6 }}>
        <Alert severity="error" data-testid="consent-error">
          {error ?? t('consent.error')}
        </Alert>
      </Container>
    );
  }

  return (
    <Container maxWidth="sm" sx={{ mt: 6 }}>
      <Paper sx={{ p: 4 }} elevation={3} data-testid="consent-page">
        <Typography variant="h5" gutterBottom>
          {t('consent.title')}
        </Typography>
        <Typography variant="body1" color="text.secondary" sx={{ mb: 2 }}>
          {t('consent.subtitle', { clientName: ctx.client_name })}
        </Typography>
        <Typography variant="subtitle2" gutterBottom>
          {t('consent.scopesHeading')}
        </Typography>
        <List dense data-testid="consent-scopes">
          {ctx.scopes.map((scope) => (
            <ListItem key={scope} disableGutters>
              <ListItemText
                primary={t(`consent.scope.${scope}`, { defaultValue: scope })}
                secondary={scope}
              />
            </ListItem>
          ))}
        </List>
        <FormControlLabel
          control={
            <Checkbox
              checked={remember}
              onChange={(e) => setRemember(e.target.checked)}
              data-testid="consent-remember"
            />
          }
          label={t('consent.remember')}
          sx={{ mt: 1 }}
        />
        <Stack direction="row" spacing={2} sx={{ mt: 3 }} justifyContent="flex-end">
          <Button
            variant="outlined"
            color="inherit"
            onClick={handleDeny}
            disabled={submitting}
            data-testid="consent-deny"
          >
            {t('consent.deny')}
          </Button>
          <Button
            variant="contained"
            color="primary"
            onClick={handleApprove}
            disabled={submitting}
            data-testid="consent-approve"
          >
            {t('consent.approve')}
          </Button>
        </Stack>
      </Paper>
    </Container>
  );
}
