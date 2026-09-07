import { Button, Box, Divider, Typography } from '@mui/material';
import { useTranslation } from 'react-i18next';

interface GoogleSignInButtonProps {
  /** data-testid prefix — e.g. `login-google-button` or `register-google-button`. */
  testId: string;
  /** Optional Spring Security `state` payload (used by /settings link flow). */
  state?: string;
  /** When true, renders an "OR" divider beneath the button. Default true. */
  withDivider?: boolean;
  /** When true, the button is inert (no href) — e.g. registration consent not yet accepted. */
  disabled?: boolean;
}

/**
 * Wave 26 (spec 018-google-oauth-signin) — brand-compliant "Continue with Google"
 * anchor that triggers a full-page navigation to Spring Security's OIDC
 * initiation endpoint. NO axios/fetch — the OAuth2 flow is browser-redirect
 * based.
 *
 * Subpath: prefixed via `import.meta.env.BASE_URL` per project rule.
 */
export default function GoogleSignInButton({
  testId,
  state,
  withDivider = true,
  disabled = false,
}: GoogleSignInButtonProps) {
  const { t } = useTranslation('auth');
  const base = import.meta.env.BASE_URL;
  const href = state
    ? `${base}oauth2/authorization/google?state=${encodeURIComponent(state)}`
    : `${base}oauth2/authorization/google`;

  return (
    <Box>
      <Button
        component="a"
        // No href when disabled so the anchor cannot navigate (consent gate).
        href={disabled ? undefined : href}
        disabled={disabled}
        fullWidth
        variant="outlined"
        size="large"
        sx={{
          mt: 1,
          mb: 1,
          textTransform: 'none',
          color: '#3c4043',
          borderColor: '#dadce0',
          backgroundColor: '#fff',
          fontWeight: 500,
          '&:hover': {
            backgroundColor: '#f8f9fa',
            borderColor: '#dadce0',
          },
        }}
        startIcon={
          <Box
            component="img"
            src={`${base}google-g.svg`}
            alt=""
            sx={{ width: 18, height: 18 }}
          />
        }
        data-testid={testId}
      >
        {t('google.continueWithGoogle')}
      </Button>
      {withDivider && (
        <Divider sx={{ my: 2 }} data-testid="auth-divider">
          <Typography variant="caption" color="text.secondary">
            {t('google.or')}
          </Typography>
        </Divider>
      )}
    </Box>
  );
}
