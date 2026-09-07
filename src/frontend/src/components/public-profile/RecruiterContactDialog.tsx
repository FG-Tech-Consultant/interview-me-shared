import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
  Dialog,
  DialogTitle,
  DialogContent,
  DialogActions,
  Button,
  TextField,
  ToggleButton,
  ToggleButtonGroup,
  Stack,
  Alert,
  CircularProgress,
  Box,
  Typography,
} from '@mui/material';
import VideoCallIcon from '@mui/icons-material/VideoCall';
import MessageIcon from '@mui/icons-material/Message';
import { recruiterContactApi } from '../../api/recruiterContactApi';
import type { RecruiterContactType } from '../../types/recruiterContact';

interface Props {
  open: boolean;
  candidateSlug: string;
  candidateName: string;
  initialType?: RecruiterContactType;
  onClose: () => void;
}

export default function RecruiterContactDialog({
  open,
  candidateSlug,
  candidateName,
  initialType = 'MESSAGE',
  onClose,
}: Props) {
  const { t } = useTranslation('recruiter-contact');
  const [contactType, setContactType] = useState<RecruiterContactType>(initialType);
  const [subject, setSubject] = useState('');
  const [body, setBody] = useState('');
  const [videoLink, setVideoLink] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [feedback, setFeedback] = useState<{ kind: 'success' | 'error'; msg: string } | null>(null);

  function reset() {
    setSubject('');
    setBody('');
    setVideoLink('');
    setFeedback(null);
  }

  async function handleSend() {
    if (!subject.trim() || !body.trim() || submitting) return;
    setSubmitting(true);
    setFeedback(null);
    try {
      const res = await recruiterContactApi.contactCandidate(candidateSlug, {
        contactType,
        subject: subject.trim(),
        body: body.trim(),
        videoLink: contactType === 'CALL_INVITE' ? videoLink.trim() || undefined : undefined,
      });
      if (res.success) {
        setFeedback({ kind: 'success', msg: t('feedback.sent') });
        setTimeout(() => {
          reset();
          onClose();
        }, 1500);
      } else {
        setFeedback({ kind: 'error', msg: res.message || t('feedback.error') });
      }
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : t('feedback.error');
      setFeedback({ kind: 'error', msg });
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <Dialog
      open={open}
      onClose={() => { if (!submitting) { reset(); onClose(); } }}
      maxWidth="sm"
      fullWidth
      data-testid="recruiter-contact-dialog"
    >
      <DialogTitle>{t('dialog.title', { name: candidateName })}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          {t('dialog.subtitle')}
        </Typography>

        <Box sx={{ mb: 2 }}>
          <Typography variant="caption" color="text.secondary" sx={{ mb: 1, display: 'block' }}>
            {t('dialog.typeLabel')}
          </Typography>
          <ToggleButtonGroup
            value={contactType}
            exclusive
            onChange={(_, val) => { if (val) setContactType(val); }}
            fullWidth
          >
            <ToggleButton value="MESSAGE" data-testid="recruiter-contact-type-message">
              <MessageIcon fontSize="small" sx={{ mr: 1 }} />
              {t('type.message')}
            </ToggleButton>
            <ToggleButton value="CALL_INVITE" data-testid="recruiter-contact-type-call">
              <VideoCallIcon fontSize="small" sx={{ mr: 1 }} />
              {t('type.callInvite')}
            </ToggleButton>
          </ToggleButtonGroup>
        </Box>

        <Stack spacing={2}>
          <TextField
            label={t('dialog.subject')}
            value={subject}
            onChange={(e) => setSubject(e.target.value)}
            fullWidth
            required
            inputProps={{ maxLength: 200, 'data-testid': 'recruiter-contact-subject' }}
          />
          <TextField
            label={t('dialog.body')}
            value={body}
            onChange={(e) => setBody(e.target.value)}
            fullWidth
            required
            multiline
            minRows={4}
            inputProps={{ maxLength: 5000, 'data-testid': 'recruiter-contact-body' }}
          />
          {contactType === 'CALL_INVITE' && (
            <TextField
              label={t('dialog.videoLink')}
              value={videoLink}
              onChange={(e) => setVideoLink(e.target.value)}
              fullWidth
              placeholder="https://meet.google.com/..."
              inputProps={{ 'data-testid': 'recruiter-contact-video-link' }}
            />
          )}
          {feedback && (
            <Alert severity={feedback.kind} data-testid="recruiter-contact-feedback">{feedback.msg}</Alert>
          )}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={() => { reset(); onClose(); }} disabled={submitting}>
          {t('dialog.cancel')}
        </Button>
        <Button
          onClick={handleSend}
          variant="contained"
          disabled={submitting || !subject.trim() || !body.trim()}
          startIcon={submitting ? <CircularProgress size={16} /> : null}
          data-testid="recruiter-contact-send"
        >
          {submitting ? t('dialog.sending') : t('dialog.send')}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
