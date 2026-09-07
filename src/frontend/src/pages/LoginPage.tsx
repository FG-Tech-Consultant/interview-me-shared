import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { useNavigate, Link, useSearchParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import {
  Box,
  Typography,
  TextField,
  Button,
  Alert,
  Paper,
  Grid,
  ToggleButton,
  ToggleButtonGroup,
  useMediaQuery,
  useTheme
} from '@mui/material';
import ChatIcon from '@mui/icons-material/Chat';
import WorkIcon from '@mui/icons-material/Work';
import ShareIcon from '@mui/icons-material/Share';
import EmailIcon from '@mui/icons-material/Email';
import BusinessIcon from '@mui/icons-material/Business';
import GroupsIcon from '@mui/icons-material/Groups';
import TrendingUpIcon from '@mui/icons-material/TrendingUp';
import { login, LoginRequest } from '../api/auth';
import { applicationApi } from '../api/applicationApi';
import AppVersion from '../components/common/AppVersion';
import LanguageSelector from '../components/layout/LanguageSelector';
import ThemeToggle from '../theme/ThemeToggle';
import GoogleSignInButton from '../components/auth/GoogleSignInButton';

function isSafeReturnTo(url: string): boolean {
  // Only allow same-origin SPA paths under /oauth2/consent or /oauth2/authorize.
  // Reject schemes (http://, javascript:, mailto:) and host overrides.
  if (!url.startsWith('/')) return false;
  if (url.startsWith('//')) return false; // protocol-relative
  return url.startsWith('/oauth2/consent') || url.startsWith('/oauth2/authorize');
}

export default function LoginPage() {
  const navigate = useNavigate();
  const { t } = useTranslation('auth');
  const { t: tLegal } = useTranslation('legal');
  const theme = useTheme();
  const isMobile = useMediaQuery(theme.breakpoints.down('md'));
  const [searchParams] = useSearchParams();
  const applyTo = searchParams.get('applyTo');
  const returnTo = searchParams.get('return_to');
  // Wave 26 (spec 018): Google OAuth2 sign-in error redirected back to /login.
  const googleError = searchParams.get('google_error');
  const initialAudience = searchParams.get('audience') === 'company' ? 'company' : 'professional';
  const [audience, setAudience] = useState<'professional' | 'company'>(initialAudience);
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [showContactEmail, setShowContactEmail] = useState(false);
  const [fieldErrors, setFieldErrors] = useState<{ email?: string; password?: string }>({});

  const loginMutation = useMutation({
    mutationFn: (data: LoginRequest) => login(data),
    onSuccess: async (auth) => {
      // OAuth2 PKCE flow returns the user to /oauth2/consent or /oauth2/authorize.
      // Anti-open-redirect: only same-origin paths under /oauth2/* are honored
      // (R-1 in spec 017). Everything else falls through to the dashboard.
      if (returnTo && isSafeReturnTo(returnTo)) {
        navigate(returnTo);
        return;
      }
      if (applyTo) {
        try {
          const app = await applicationApi.applyToJob(applyTo);
          navigate(`/jobs/${app.jobSlug}?applied=${app.alreadyExisted ? 'existing' : 'new'}`);
          return;
        } catch {
          // Apply failed (job inactive/not found); fall through to role-based dashboard.
        }
      }
      navigate(auth.role === 'COMPANY_ADMIN' ? '/company/dashboard' : '/dashboard');
    },
    onError: (err: unknown) => {
      // Backend may return per-field errors when JSR-303 validation rejects the
      // input (e.g. typo in the email). Surface those at the field instead of
      // the generic banner so the user can fix the right input.
      const data = (err as { response?: { data?: { fieldErrors?: Record<string, string> } } })?.response?.data;
      if (data?.fieldErrors) {
        setFieldErrors(data.fieldErrors);
      } else {
        setFieldErrors({});
      }
    }
  });

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setFieldErrors({});
    // Trim before sending — leading / trailing whitespace from autocomplete or
    // mobile keyboards is the most common cause of "Email must be valid" 400s.
    loginMutation.mutate({ email: email.trim(), password: password.trim() });
  };

  const professionalBullets = [
    { icon: <ChatIcon color="primary" />, text: t('login.heroBullet1') },
    { icon: <WorkIcon color="primary" />, text: t('login.heroBullet2') },
    { icon: <ShareIcon color="primary" />, text: t('login.heroBullet3') },
  ];
  const companyBullets = [
    { icon: <BusinessIcon color="secondary" />, text: t('login.companyHeroBullet1') },
    { icon: <GroupsIcon color="secondary" />, text: t('login.companyHeroBullet2') },
    { icon: <TrendingUpIcon color="secondary" />, text: t('login.companyHeroBullet3') },
  ];
  const isCompany = audience === 'company';
  const bullets = isCompany ? companyBullets : professionalBullets;
  const heroTitle = isCompany ? t('login.companyHeroTitle') : t('login.heroTitle');
  const heroSubtitle = isCompany ? t('login.companyHeroSubtitle') : t('login.heroSubtitle');
  const registerLink = isCompany ? '/company/register' : '/register';
  const noAccountKey = isCompany ? 'login.noAccountCompany' : 'login.noAccount';

  return (
    <Box sx={{ minHeight: '100vh', display: 'flex', alignItems: 'center', bgcolor: 'background.default' }}>
      <Box sx={{ position: 'absolute', top: 16, right: 16 }}>
        <ThemeToggle />
        <LanguageSelector />
      </Box>
      <Grid container sx={{ maxWidth: 1000, mx: 'auto', px: 2 }}>
        {/* Left — Login Form */}
        <Grid item xs={12} md={5}>
          <Paper elevation={3} sx={{ p: 4 }}>
            <Typography component="h1" variant="h4" align="center" gutterBottom>
              {t('login.title')}
            </Typography>

            <Box sx={{ display: 'flex', justifyContent: 'center', mb: 2 }}>
              <ToggleButtonGroup
                value={audience}
                exclusive
                onChange={(_, val) => { if (val) setAudience(val); }}
                size="small"
                color={isCompany ? 'secondary' : 'primary'}
                data-testid="login-audience-toggle"
              >
                <ToggleButton value="professional" data-testid="login-audience-professional">
                  {t('login.audienceProfessional')}
                </ToggleButton>
                <ToggleButton value="company" data-testid="login-audience-company">
                  {t('login.audienceCompany')}
                </ToggleButton>
              </ToggleButtonGroup>
            </Box>

            {loginMutation.isError && Object.keys(fieldErrors).length === 0 && (
              <Alert severity="error" sx={{ mb: 2 }} data-testid="login-error-alert">
                {(loginMutation.error as { response?: { data?: { message?: string } } })?.response?.data?.message
                  || t('login.errorDefault')}
              </Alert>
            )}

            {googleError && (
              <Alert
                severity={googleError === 'cancelled' ? 'info' : 'error'}
                sx={{ mb: 2 }}
                data-testid="login-google-error-alert"
              >
                {googleError === 'email_not_verified'
                  ? t('google.errorEmailNotVerified')
                  : googleError === 'account_mismatch'
                    ? t('google.errorAccountMismatch')
                    : googleError === 'cancelled'
                      ? t('google.errorCancelled')
                      : t('google.errorInternal')}
              </Alert>
            )}

            {!isCompany && (
              <GoogleSignInButton testId="login-google-button" />
            )}

            <Box component="form" onSubmit={handleSubmit} sx={{ mt: 2 }}>
              <TextField
                margin="normal"
                required
                fullWidth
                id="email"
                label={t('login.emailLabel')}
                name="email"
                autoComplete="email"
                autoFocus
                value={email}
                onChange={(e) => {
                  setEmail(e.target.value);
                  if (fieldErrors.email) setFieldErrors((prev) => ({ ...prev, email: undefined }));
                }}
                error={!!fieldErrors.email}
                helperText={fieldErrors.email}
              />
              <TextField
                margin="normal"
                required
                fullWidth
                name="password"
                label={t('login.passwordLabel')}
                type="password"
                id="password"
                autoComplete="current-password"
                value={password}
                onChange={(e) => {
                  setPassword(e.target.value);
                  if (fieldErrors.password) setFieldErrors((prev) => ({ ...prev, password: undefined }));
                }}
                error={!!fieldErrors.password}
                helperText={fieldErrors.password}
              />
              <Button
                type="submit"
                fullWidth
                variant="contained"
                color={isCompany ? 'secondary' : 'primary'}
                sx={{ mt: 3, mb: 2 }}
                disabled={loginMutation.isPending}
                data-testid="login-submit"
              >
                {loginMutation.isPending ? t('login.submitting') : t('login.submitButton')}
              </Button>
              <Box sx={{ textAlign: 'center' }}>
                <Link
                  to={applyTo ? `${registerLink}?applyTo=${encodeURIComponent(applyTo)}` : registerLink}
                  style={{ textDecoration: 'none' }}
                  data-testid="login-no-account-link"
                >
                  <Typography variant="body2" color={isCompany ? 'secondary' : 'primary'}>
                    {t(noAccountKey)}
                  </Typography>
                </Link>
              </Box>
            </Box>
          </Paper>
          {/* Spec 039 — legal footer links (REQ-006). */}
          <Box sx={{ mt: 2, textAlign: 'center', display: 'flex', justifyContent: 'center', gap: 2 }} data-testid="login-legal-links">
            <Link to="/legal/terms" style={{ textDecoration: 'none' }}>
              <Typography variant="body2" color="primary">{tLegal('common.linkTerms')}</Typography>
            </Link>
            <Link to="/legal/privacy" style={{ textDecoration: 'none' }}>
              <Typography variant="body2" color="primary">{tLegal('common.linkPrivacy')}</Typography>
            </Link>
          </Box>
          <Box sx={{ mt: 1, textAlign: 'center', display: 'flex', justifyContent: 'center', alignItems: 'center', gap: 1 }}>
            <Typography variant="body2" color="text.secondary">
              Created and &copy; by{' '}
              <a href="https://github.com/fhgomes" target="_blank" rel="noopener noreferrer" style={{ color: 'inherit' }}>
                fhgomes
              </a>
            </Typography>
            <AppVersion sx={{}} />
          </Box>
        </Grid>

        {/* Right — Hero Text */}
        <Grid item xs={12} md={7}>
          <Box sx={{
            pl: isMobile ? 0 : 6,
            pt: isMobile ? 4 : 0,
            display: 'flex',
            flexDirection: 'column',
            justifyContent: 'center',
            height: '100%'
          }}>
            <Typography variant="h4" fontWeight={700} gutterBottom color={isCompany ? 'secondary.main' : 'primary.main'}>
              {heroTitle}
            </Typography>
            <Typography variant="body1" color="text.secondary" sx={{ mb: 3 }}>
              {heroSubtitle}
            </Typography>

            {bullets.map((b, i) => (
              <Box key={i} sx={{ display: 'flex', alignItems: 'center', mb: 1.5 }}>
                {b.icon}
                <Typography variant="body1" sx={{ ml: 1.5 }}>{b.text}</Typography>
              </Box>
            ))}

            <Box sx={{ mt: 3 }}>
              <Link to="/about" style={{ textDecoration: 'none' }}>
                <Typography variant="body2" color="primary" fontWeight={500}>
                  {t('login.learnMore')} &rarr;
                </Typography>
              </Link>
            </Box>

            <Box sx={{ display: 'flex', alignItems: 'center', mt: 2 }}>
              <EmailIcon fontSize="small" color="primary" sx={{ mr: 0.5 }} />
              <Typography variant="body2" color="text.secondary">
                {t('login.contact')} —{' '}
                {showContactEmail ? (
                  <a href="mailto:fernando@fhgomes.com" style={{ color: 'inherit' }}>
                    {t('login.contactEmail')}
                  </a>
                ) : (
                  <Typography
                    component="span"
                    variant="body2"
                    color="primary"
                    sx={{ cursor: 'pointer', textDecoration: 'underline' }}
                    onClick={() => setShowContactEmail(true)}
                  >
                    {t('login.contactClickHere')}
                  </Typography>
                )}
              </Typography>
            </Box>
          </Box>
        </Grid>
      </Grid>
    </Box>
  );
}
