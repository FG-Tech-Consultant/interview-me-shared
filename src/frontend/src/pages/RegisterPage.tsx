import { useState } from 'react';
import { useMutation } from '@tanstack/react-query';
import { useNavigate, Link, useSearchParams } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import { normalizeLocale } from '../constants/locales';
import {
  Container,
  Box,
  Typography,
  TextField,
  Button,
  Alert,
  Paper,
  InputAdornment,
  FormHelperText,
  Collapse,
  Divider
} from '@mui/material';
import CheckCircleOutlineIcon from '@mui/icons-material/CheckCircleOutline';
import HighlightOffIcon from '@mui/icons-material/HighlightOff';
import { register, RegisterRequest } from '../api/auth';
import { applicationApi } from '../api/applicationApi';
import LanguageSelector from '../components/layout/LanguageSelector';
import ThemeToggle from '../theme/ThemeToggle';
import AppVersion from '../components/common/AppVersion';
import GoogleSignInButton from '../components/auth/GoogleSignInButton';
import TurnstileWidget from '../components/auth/TurnstileWidget';
import ConsentChecklist from '../components/common/ConsentChecklist';
import { isValidCpf, stripCpfFormatting } from '../utils/cpfValidator';

interface FieldErrors {
  email?: string;
  password?: string;
  tenantName?: string;
  cpf?: string;
  /** Spec 039 — server-side @AssertTrue on Terms/Privacy acceptance. */
  termsAccepted?: string;
}

function isSafeReturnTo(url: string): boolean {
  if (!url.startsWith('/')) return false;
  if (url.startsWith('//')) return false;
  return url.startsWith('/oauth2/consent') || url.startsWith('/oauth2/authorize');
}

// PM feedback 2026-05-06 #6 — Turnstile site key (public). Empty string = bypass
// (local dev / preview). When set in prod, the widget renders and gates submit.
const TURNSTILE_SITE_KEY = (import.meta.env.VITE_TURNSTILE_SITE_KEY ?? '') as string;

/**
 * Translates a backend i18n key (e.g. "errors.cpfInvalid") returned in the
 * fieldErrors map into a localized helperText. Falls back to the raw key
 * if the translation is missing so we never show an empty string.
 */
function translateFieldError(t: (key: string) => string, raw: string | undefined): string | undefined {
  if (!raw) return raw;
  if (raw.startsWith('errors.')) {
    const translated = t(raw);
    return translated === raw ? raw : translated;
  }
  return raw;
}

export default function RegisterPage() {
  const navigate = useNavigate();
  const { t, i18n } = useTranslation('auth');
  const { t: tErrors } = useTranslation('errors');
  const { t: tLegal } = useTranslation('legal');
  const [searchParams] = useSearchParams();
  const applyTo = searchParams.get('applyTo');
  const returnTo = searchParams.get('return_to');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [tenantName, setTenantName] = useState('');
  const [cpf, setCpf] = useState('');
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({});
  const [turnstileToken, setTurnstileToken] = useState<string>('');
  const [captchaError, setCaptchaError] = useState<string>('');
  // Spec 039 — explicit Terms/Privacy acceptance gates submit (backend
  // re-validates independently, so this is UX not security).
  const [termsAccepted, setTermsAccepted] = useState(false);
  // Google-first signup (v1.74.2) — the email/password form is hidden until
  // the user explicitly chooses "Create account with email".
  const [showEmailForm, setShowEmailForm] = useState(false);

  const captchaRequired = TURNSTILE_SITE_KEY.length > 0;
  const captchaSatisfied = !captchaRequired || turnstileToken.length > 0;

  // 2026-05-06 PM feedback #5 — inline checksum feedback. We compute three
  // states: empty (no icon), valid (green check), invalid (red X). The
  // server-side @CpfValid + @NotBlank still gate submission; this is just
  // a UX fast path so users notice typos before clicking Submit.
  const cpfDigits = stripCpfFormatting(cpf);
  const cpfStateValid = cpfDigits.length === 11 && isValidCpf(cpf);
  const cpfStateInvalid = cpfDigits.length === 11 && !isValidCpf(cpf);

  const registerMutation = useMutation({
    mutationFn: (data: RegisterRequest) => register(data),
    onSuccess: async () => {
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
          // Apply failed (job inactive/not found); fall through to dashboard so the
          // brand-new account is at least logged in instead of stuck on /register.
        }
      }
      navigate('/dashboard');
    },
    onError: (error: any) => {
      const data = error?.response?.data;
      if (data?.code === 'CAPTCHA_INVALID') {
        setTurnstileToken('');
        setCaptchaError(tErrors('error.captchaInvalid'));
        setFieldErrors({});
        return;
      }
      if (data?.message === 'errors.cpfAlreadyRegistered') {
        setFieldErrors({ cpf: 'errors.cpfAlreadyRegistered' });
        return;
      }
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
    setCaptchaError('');
    registerMutation.mutate({
      email: email.trim(),
      password: password.trim(),
      tenantName: tenantName.trim(),
      cpf: stripCpfFormatting(cpf),
      turnstileToken: turnstileToken || undefined,
      termsAccepted,
      locale: normalizeLocale(i18n.language),
    });
  };

  const hasFieldErrors = Object.keys(fieldErrors).length > 0;
  const showGenericError = registerMutation.isError && !hasFieldErrors && !captchaError;

  // CPF helperText resolution priority:
  //   1. server-side fieldError (e.g. errors.cpfAlreadyRegistered)
  //   2. inline-invalid checksum hint
  //   3. default helper copy
  const cpfHelperText = (() => {
    if (fieldErrors.cpf) {
      return translateFieldError(tErrors, fieldErrors.cpf);
    }
    if (cpfStateInvalid) {
      return tErrors('errors.cpfInvalid');
    }
    return t('register.cpfHelper');
  })();

  return (
    <Container maxWidth="sm">
      <Box sx={{ position: 'absolute', top: 16, right: 16 }}>
        <ThemeToggle />
        <LanguageSelector />
      </Box>
      <Box sx={{ mt: 8, display: 'flex', flexDirection: 'column', alignItems: 'center' }}>
        <Paper elevation={3} sx={{ p: 4, width: '100%' }}>
          <Typography component="h1" variant="h4" align="center" gutterBottom>
            {t('register.title')}
          </Typography>

          {showGenericError && (
            <Alert severity="error" sx={{ mb: 2 }}>
              {(registerMutation.error as any)?.response?.data?.message || t('register.errorDefault')}
            </Alert>
          )}

          {captchaError && (
            <Alert severity="error" sx={{ mb: 2 }} data-testid="register-captcha-error">
              {captchaError}
            </Alert>
          )}

          {/* Google-first signup (v1.74.2): Google gated on the consent block
              below; the email/password form is revealed on demand. */}
          <GoogleSignInButton testId="register-google-button" disabled={!termsAccepted} withDivider={false} />
          {!termsAccepted && (
            <Typography
              variant="caption"
              color="text.secondary"
              sx={{ display: 'block', textAlign: 'center', mt: 1 }}
              data-testid="register-google-consent-hint"
            >
              {tLegal('consent.googleGate')}
            </Typography>
          )}

          {/* Spec 039 — mandatory Terms/Privacy acceptance (REQ-002). Single
              checkbox (v1.74.0); gates BOTH Google and the email form. */}
          <Box sx={{ mt: 2 }}>
            <ConsentChecklist
              checked={termsAccepted}
              onChange={(checked) => {
                setTermsAccepted(checked);
                if (fieldErrors.termsAccepted) {
                  setFieldErrors((prev) => ({ ...prev, termsAccepted: undefined }));
                }
              }}
              testIdPrefix="register-terms"
            />
          </Box>
          {!!fieldErrors.termsAccepted && (
            <FormHelperText error data-testid="register-terms-error">
              {tLegal('consent.registrationRequired')}
            </FormHelperText>
          )}

          <Divider sx={{ my: 2 }} data-testid="auth-divider">
            <Typography variant="caption" color="text.secondary">
              {t('google.or')}
            </Typography>
          </Divider>

          {!showEmailForm && (
            <Button
              fullWidth
              variant="outlined"
              size="large"
              onClick={() => setShowEmailForm(true)}
              data-testid="register-email-toggle"
            >
              {t('register.emailToggle')}
            </Button>
          )}

          <Collapse in={showEmailForm} unmountOnExit>
          <Box component="form" onSubmit={handleSubmit} sx={{ mt: 1 }}>
            <TextField
              margin="normal"
              required
              fullWidth
              id="email"
              label={t('register.emailLabel')}
              name="email"
              autoComplete="email"
              autoFocus
              value={email}
              onChange={(e) => {
                setEmail(e.target.value);
                if (fieldErrors.email) {
                  setFieldErrors((prev) => ({ ...prev, email: undefined }));
                }
              }}
              error={!!fieldErrors.email}
              helperText={translateFieldError(tErrors, fieldErrors.email)}
            />
            <TextField
              margin="normal"
              required
              fullWidth
              name="password"
              label={t('register.passwordLabel')}
              type="password"
              id="password"
              autoComplete="new-password"
              value={password}
              onChange={(e) => {
                setPassword(e.target.value);
                if (fieldErrors.password) {
                  setFieldErrors((prev) => ({ ...prev, password: undefined }));
                }
              }}
              error={!!fieldErrors.password}
              helperText={translateFieldError(tErrors, fieldErrors.password) || t('register.passwordHelper')}
            />
            <TextField
              margin="normal"
              required
              fullWidth
              id="tenantName"
              label={t('register.personalNameLabel')}
              name="tenantName"
              placeholder={t('register.personalNamePlaceholder')}
              value={tenantName}
              onChange={(e) => {
                setTenantName(e.target.value);
                if (fieldErrors.tenantName) {
                  setFieldErrors((prev) => ({ ...prev, tenantName: undefined }));
                }
              }}
              error={!!fieldErrors.tenantName}
              helperText={translateFieldError(tErrors, fieldErrors.tenantName) || t('register.personalNameHelper')}
            />
            <TextField
              margin="normal"
              required
              fullWidth
              id="cpf"
              label={t('register.cpfLabel')}
              name="cpf"
              autoComplete="off"
              inputProps={{
                'data-testid': 'register-cpf-input',
                inputMode: 'numeric',
                maxLength: 14,
              }}
              value={cpf}
              onChange={(e) => {
                setCpf(e.target.value);
                if (fieldErrors.cpf) {
                  setFieldErrors((prev) => ({ ...prev, cpf: undefined }));
                }
              }}
              error={!!fieldErrors.cpf || cpfStateInvalid}
              helperText={cpfHelperText}
              InputProps={{
                endAdornment: (
                  <InputAdornment position="end">
                    {cpfStateValid && (
                      <CheckCircleOutlineIcon
                        color="success"
                        data-testid="register-cpf-valid-icon"
                      />
                    )}
                    {cpfStateInvalid && (
                      <HighlightOffIcon
                        color="error"
                        data-testid="register-cpf-invalid-icon"
                      />
                    )}
                  </InputAdornment>
                ),
              }}
            />
            {captchaRequired && (
              <>
                <TurnstileWidget
                  siteKey={TURNSTILE_SITE_KEY}
                  onVerify={(token) => {
                    setTurnstileToken(token);
                    setCaptchaError('');
                  }}
                  onExpire={() => setTurnstileToken('')}
                  onError={() => setTurnstileToken('')}
                  testId="register-turnstile"
                />
                <Typography
                  variant="caption"
                  color="text.secondary"
                  sx={{ display: 'block', textAlign: 'center', mt: 1 }}
                >
                  {t('register.captchaHelper')}
                </Typography>
              </>
            )}
            <Button
              type="submit"
              fullWidth
              variant="contained"
              sx={{ mt: 3, mb: 2 }}
              disabled={registerMutation.isPending || !captchaSatisfied || !termsAccepted || (cpfDigits.length === 11 && !cpfStateValid)}
              data-testid="register-submit-button"
            >
              {registerMutation.isPending ? t('register.submitting') : t('register.submitButton')}
            </Button>
          </Box>
          </Collapse>
          <Box sx={{ textAlign: 'center', mt: 2 }}>
            <Link to={applyTo ? `/login?applyTo=${encodeURIComponent(applyTo)}` : '/login'} style={{ textDecoration: 'none' }}>
              <Typography variant="body2" color="primary">
                {t('register.hasAccount')}
              </Typography>
            </Link>
          </Box>
        </Paper>
        {/* Spec 039 — legal footer links (REQ-006). */}
        <Box sx={{ mt: 2, display: 'flex', justifyContent: 'center', gap: 2 }} data-testid="register-legal-links">
          <Link to="/legal/terms" style={{ textDecoration: 'none' }}>
            <Typography variant="body2" color="primary">{tLegal('common.linkTerms')}</Typography>
          </Link>
          <Link to="/legal/privacy" style={{ textDecoration: 'none' }}>
            <Typography variant="body2" color="primary">{tLegal('common.linkPrivacy')}</Typography>
          </Link>
        </Box>
        <AppVersion sx={{ mt: 1 }} />
      </Box>
    </Container>
  );
}
