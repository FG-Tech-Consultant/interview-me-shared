import React, { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { Box, Button, TextField, Typography, Alert } from '@mui/material';
import { chatApi } from '../../api/chatApi';

interface ChatLeaveContactFormProps {
  slug: string;
  visitorToken: string | null;
}

/**
 * Spec 048 — shown when the owner's chat credits are exhausted: the visitor can
 * leave name + email (+ optional note) so the owner follows up. Submits to the
 * public contact-request endpoint (consent-gated by visitorToken).
 */
export const ChatLeaveContactForm: React.FC<ChatLeaveContactFormProps> = ({ slug, visitorToken }) => {
  const { t } = useTranslation('chat');
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [note, setNote] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [done, setDone] = useState(false);
  const [error, setError] = useState<string | null>(null);

  if (!visitorToken) return null;

  if (done) {
    return (
      <Alert severity="success" sx={{ mx: 2, my: 1 }} data-testid="leave-contact-success">
        {t('contactForm.thanks')}
      </Alert>
    );
  }

  const canSubmit = name.trim().length > 0 && /.+@.+\..+/.test(email.trim()) && !submitting;

  const handleSubmit = async () => {
    setSubmitting(true);
    setError(null);
    try {
      await chatApi.leaveContact(slug, {
        visitorToken,
        name: name.trim(),
        email: email.trim(),
        message: note.trim() || undefined,
      });
      setDone(true);
    } catch {
      setError(t('contactForm.error'));
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <Box sx={{ mx: 2, my: 1, p: 1.5, bgcolor: 'action.hover', borderRadius: 2 }} data-testid="leave-contact-form">
      <Typography variant="body2" sx={{ mb: 1 }}>
        {t('contactForm.title')}
      </Typography>
      <TextField
        size="small"
        fullWidth
        label={t('contactForm.name')}
        value={name}
        onChange={(e) => setName(e.target.value)}
        sx={{ mb: 1 }}
        inputProps={{ maxLength: 120, 'data-testid': 'leave-contact-name' }}
      />
      <TextField
        size="small"
        fullWidth
        type="email"
        label={t('contactForm.email')}
        value={email}
        onChange={(e) => setEmail(e.target.value)}
        sx={{ mb: 1 }}
        inputProps={{ maxLength: 254, 'data-testid': 'leave-contact-email' }}
      />
      <TextField
        size="small"
        fullWidth
        multiline
        minRows={2}
        label={t('contactForm.message')}
        value={note}
        onChange={(e) => setNote(e.target.value)}
        sx={{ mb: 1 }}
        inputProps={{ maxLength: 2000, 'data-testid': 'leave-contact-message' }}
      />
      {error && (
        <Alert severity="error" sx={{ mb: 1 }}>
          {error}
        </Alert>
      )}
      <Button
        variant="contained"
        size="small"
        fullWidth
        disabled={!canSubmit}
        onClick={handleSubmit}
        data-testid="leave-contact-submit"
      >
        {submitting ? t('contactForm.sending') : t('contactForm.submit')}
      </Button>
    </Box>
  );
};
