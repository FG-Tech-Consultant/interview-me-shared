import React, { useState, useCallback } from 'react';
import { Trans, useTranslation } from 'react-i18next';
import { Link } from 'react-router-dom';
import { Box, Button, Typography, Alert } from '@mui/material';
import VerifiedUserOutlinedIcon from '@mui/icons-material/VerifiedUserOutlined';

interface ChatConsentGateProps {
  /** Performs the server-side consent recording; throws on failure. */
  onProceed: () => Promise<unknown>;
  /** Called after onProceed resolves — unlock the chat. */
  onAccepted: () => void;
}

/**
 * Spec 040 — reusable in-chat consent gate (profile chat + JobFit chat).
 * Replaces the always-visible ChatConsentNotice that cluttered the input: the
 * disclaimer now appears once, as the first thing in the conversation, with an
 * explicit "Proceed" action. `onProceed` performs the surface-specific consent
 * recording (ip/user-agent/locale + accepted versions) server-side; the input
 * unlocks only after it resolves.
 */
export const ChatConsentGate: React.FC<ChatConsentGateProps> = ({ onProceed, onAccepted }) => {
  const { t } = useTranslation(['chat', 'legal']);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const handleProceed = useCallback(async () => {
    setLoading(true);
    setError(null);
    try {
      await onProceed();
      onAccepted();
    } catch {
      setError(t('chat:consent.error'));
    } finally {
      setLoading(false);
    }
  }, [onProceed, onAccepted, t]);

  return (
    <Box
      data-testid="chat-consent-gate"
      sx={{
        m: 1.5,
        p: 2,
        borderRadius: 2,
        border: 1,
        borderColor: 'divider',
        bgcolor: 'action.hover',
      }}
    >
      <Box sx={{ display: 'flex', alignItems: 'center', gap: 1, mb: 1 }}>
        <VerifiedUserOutlinedIcon fontSize="small" color="primary" />
        <Typography variant="subtitle2" fontWeight={700}>
          {t('chat:consent.title')}
        </Typography>
      </Box>

      <Typography variant="body2" color="text.secondary" sx={{ lineHeight: 1.5, mb: 2 }}>
        <Trans
          t={t}
          i18nKey="legal:consent.chatNotice"
          components={{
            terms: <Link to="/legal/terms" target="_blank" rel="noopener" />,
            privacy: <Link to="/legal/privacy" target="_blank" rel="noopener" />,
          }}
        />
      </Typography>

      {error && (
        <Alert severity="error" sx={{ mb: 1.5 }} data-testid="chat-consent-error">
          {error}
        </Alert>
      )}

      <Button
        fullWidth
        variant="contained"
        onClick={handleProceed}
        disabled={loading}
        data-testid="chat-consent-proceed"
      >
        {loading ? t('chat:consent.proceeding') : t('chat:consent.proceed')}
      </Button>
    </Box>
  );
};
