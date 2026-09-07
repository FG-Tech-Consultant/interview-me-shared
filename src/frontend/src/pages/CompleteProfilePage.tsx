import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import {
  Container,
  Box,
  Typography,
  TextField,
  Button,
  Paper,
  InputAdornment,
} from '@mui/material';
import CheckCircleOutlineIcon from '@mui/icons-material/CheckCircleOutline';
import HighlightOffIcon from '@mui/icons-material/HighlightOff';
import { completeProfile, CompleteProfileRequest } from '../api/auth';
import LanguageSelector from '../components/layout/LanguageSelector';
import ThemeToggle from '../theme/ThemeToggle';
import AppVersion from '../components/common/AppVersion';
import { isValidCpf, stripCpfFormatting } from '../utils/cpfValidator';

interface FieldErrors {
  cpf?: string;
}

/**
 * 2026-05-06 PM feedback #5 (gap A) — post-signup CPF capture gate.
 *
 * <p>The route guard ({@code RequireCpf}) brings users here when the
 * server reports {@code cpfRequired: true} on {@code /auth/me}. Mirrors
 * the inline CPF UX from {@code RegisterPage} so the user sees the same
 * checksum feedback (green check / red X) before submitting.
 *
 * <p>On success, refresh the cached {@code /auth/me} query so the guard
 * flips and routes to {@code /dashboard} on the next render.
 */
function translateFieldError(t: (key: string) => string, raw: string | undefined): string | undefined {
  if (!raw) return raw;
  if (raw.startsWith('errors.')) {
    const translated = t(raw);
    return translated === raw ? raw : translated;
  }
  return raw;
}

export default function CompleteProfilePage() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { t } = useTranslation('auth');
  const { t: tErrors } = useTranslation('errors');
  const [cpf, setCpf] = useState('');
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({});

  const cpfDigits = stripCpfFormatting(cpf);
  const cpfStateValid = cpfDigits.length === 11 && isValidCpf(cpf);
  const cpfStateInvalid = cpfDigits.length === 11 && !isValidCpf(cpf);

  const completeMutation = useMutation({
    mutationFn: (data: CompleteProfileRequest) => completeProfile(data),
    onSuccess: async () => {
      // Invalidate every cached /auth/me copy so RequireCpf reads the
      // fresh cpfRequired=false on the next render and lets the user
      // through to the real app.
      await queryClient.invalidateQueries({ queryKey: ['auth', 'me'] });
      // 2026-05-07 bug fix — also invalidate the Profile editor cache so
      // the CPF surface there reflects the just-saved value the next
      // time the user opens it. Without this, useCurrentProfile holds a
      // stale 5-minute response with cpf=null and the editor shows
      // "CPF não cadastrado" even though the User row now carries the CPF.
      await queryClient.invalidateQueries({ queryKey: ['profiles'] });
      navigate('/dashboard', { replace: true });
    },
    onError: (error: any) => {
      const data = error?.response?.data;
      if (data?.message === 'errors.cpfAlreadyRegistered') {
        setFieldErrors({ cpf: 'errors.cpfAlreadyRegistered' });
        return;
      }
      if (data?.fieldErrors) {
        setFieldErrors(data.fieldErrors);
      } else {
        setFieldErrors({ cpf: 'errors.cpfInvalid' });
      }
    },
  });

  const handleSubmit = (e: React.FormEvent) => {
    e.preventDefault();
    setFieldErrors({});
    completeMutation.mutate({ cpf: stripCpfFormatting(cpf) });
  };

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
    return t('completeProfile.cpfHelper');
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
            {t('completeProfile.title')}
          </Typography>
          <Typography variant="body2" color="text.secondary" align="center" sx={{ mb: 3 }}>
            {t('completeProfile.subtitle')}
          </Typography>

          <Box component="form" onSubmit={handleSubmit}>
            <TextField
              margin="normal"
              required
              fullWidth
              autoFocus
              id="cpf"
              label={t('completeProfile.cpfLabel')}
              name="cpf"
              autoComplete="off"
              inputProps={{
                'data-testid': 'complete-profile-cpf-input',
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
                        data-testid="complete-profile-cpf-valid-icon"
                      />
                    )}
                    {cpfStateInvalid && (
                      <HighlightOffIcon
                        color="error"
                        data-testid="complete-profile-cpf-invalid-icon"
                      />
                    )}
                  </InputAdornment>
                ),
              }}
            />
            <Button
              type="submit"
              fullWidth
              variant="contained"
              sx={{ mt: 3, mb: 2 }}
              disabled={
                completeMutation.isPending ||
                !cpfStateValid
              }
              data-testid="complete-profile-submit-button"
            >
              {completeMutation.isPending
                ? t('completeProfile.submitting')
                : t('completeProfile.submitButton')}
            </Button>
          </Box>
        </Paper>
        <AppVersion sx={{ mt: 2 }} />
      </Box>
    </Container>
  );
}
