import { useState } from 'react';
import { useSearchParams, useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { normalizeLocale } from '../constants/locales';
import { Container, Box, Paper, Typography, TextField, Button, Alert } from '@mui/material';
import { claim } from '../api/auth';
import ConsentChecklist from '../components/common/ConsentChecklist';
import ThemeToggle from '../theme/ThemeToggle';
import LanguageSelector from '../components/layout/LanguageSelector';
import AppVersion from '../components/common/AppVersion';

/**
 * Spec 041 — a professional claims an account a partner (e.g. mini-mentor)
 * provisioned for them: sets a password + accepts the Terms/Privacy, then is
 * auto-logged-in. The one-time token arrives in the `?token=` query.
 */
export default function ClaimPage() {
  const { t, i18n } = useTranslation('auth');
  const [params] = useSearchParams();
  const token = params.get('token') || '';
  const navigate = useNavigate();

  const [password, setPassword] = useState('');
  const [accepted, setAccepted] = useState(false);
  const [error, setError] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError('');
    setSubmitting(true);
    try {
      await claim({ token, password, termsAccepted: accepted, locale: normalizeLocale(i18n.language) });
      navigate('/profile');
    } catch (err: unknown) {
      const msg = (err as { response?: { data?: { message?: string } } })?.response?.data?.message;
      setError(msg || t('claim.error'));
    } finally {
      setSubmitting(false);
    }
  };

  if (!token) {
    return (
      <Container maxWidth="sm">
        <Box sx={{ mt: 8 }}>
          <Alert severity="error" data-testid="claim-no-token">{t('claim.noToken')}</Alert>
        </Box>
      </Container>
    );
  }

  return (
    <Container maxWidth="sm">
      <Box sx={{ position: 'absolute', top: 16, right: 16 }}>
        <ThemeToggle />
        <LanguageSelector />
      </Box>
      <Box sx={{ mt: 8, display: 'flex', flexDirection: 'column', alignItems: 'center' }}>
        <Paper elevation={3} sx={{ p: 4, width: '100%' }}>
          <Typography component="h1" variant="h4" align="center" gutterBottom>
            {t('claim.title')}
          </Typography>
          <Typography variant="body2" color="text.secondary" align="center" sx={{ mb: 3 }}>
            {t('claim.subtitle')}
          </Typography>
          {error && (
            <Alert severity="error" sx={{ mb: 2 }} data-testid="claim-error">{error}</Alert>
          )}
          <Box component="form" onSubmit={handleSubmit}>
            <TextField
              margin="normal"
              required
              fullWidth
              type="password"
              label={t('claim.passwordLabel')}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              inputProps={{ 'data-testid': 'claim-password' }}
              autoFocus
              helperText={t('register.passwordHelper')}
            />
            <Box sx={{ mt: 2 }}>
              <ConsentChecklist checked={accepted} onChange={setAccepted} testIdPrefix="claim-terms" />
            </Box>
            <Button
              type="submit"
              fullWidth
              variant="contained"
              sx={{ mt: 3, mb: 1 }}
              disabled={submitting || password.length < 8 || !accepted}
              data-testid="claim-submit"
            >
              {submitting ? t('claim.submitting') : t('claim.submit')}
            </Button>
          </Box>
        </Paper>
        <AppVersion sx={{ mt: 2 }} />
      </Box>
    </Container>
  );
}
