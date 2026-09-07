import { Trans, useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Typography } from '@mui/material';

/**
 * Spec 039 — implied-consent notice for anonymous chat surfaces (public
 * profile chat + job-fit chat). Shown before the first message; proceeding
 * is recorded server-side as ANON_CHAT consent (once per session).
 */
export default function ChatConsentNotice() {
  const { t } = useTranslation('legal');
  return (
    <Typography
      variant="caption"
      color="text.secondary"
      sx={{ display: 'block', px: 1.5, pb: 0.5, lineHeight: 1.3 }}
      data-testid="chat-consent-notice"
    >
      <Trans
        t={t}
        i18nKey="consent.chatNotice"
        components={{
          terms: <Link to="/legal/terms" target="_blank" rel="noopener" />,
          privacy: <Link to="/legal/privacy" target="_blank" rel="noopener" />,
        }}
      />
    </Typography>
  );
}
