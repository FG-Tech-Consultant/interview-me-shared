import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
  Dialog,
  DialogTitle,
  DialogContent,
  DialogActions,
  Button,
  TextField,
  Stack,
  Alert,
  CircularProgress,
  Typography,
  FormControlLabel,
  Checkbox,
} from '@mui/material';
import axios from 'axios';
import { attachUiLocale } from '../../api/uiLocale';
import type { JobFitScore } from '../../types/publicJob';
import ConsentChecklist from '../common/ConsentChecklist';
import { acceptJobFitConsent } from '../../api/legalApi';
import { getOrCreateJobFitVisitor, hasJobFitConsent, markJobFitConsent } from '../../utils/jobfitConsent';

const publicClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: { 'Content-Type': 'application/json' },
});
attachUiLocale(publicClient);

interface Props {
  open: boolean;
  jobSlug: string;
  jobTitle: string;
  chatSessionToken: string | null;
  latestScore: JobFitScore | null;
  onClose: () => void;
}

export default function LeaveContactDialog({
  open,
  jobSlug,
  jobTitle,
  chatSessionToken,
  latestScore,
  onClose,
}: Props) {
  const { t } = useTranslation('public-job');
  const [name, setName] = useState('');
  const [email, setEmail] = useState('');
  const [phone, setPhone] = useState('');
  const [linkedin, setLinkedin] = useState('');
  const [otherLinks, setOtherLinks] = useState('');
  const [notes, setNotes] = useState('');
  // Default TRUE per Fernando 2026-05-06: most candidates want the recruiter
  // to see the conversation context. Opt-out is one click.
  const [shareConversation, setShareConversation] = useState(true);
  // Consent — this form collects PII and forwards it to the recruiter, so it is
  // gated on accepting Privacy + Terms + AI processing (one box).
  const [consentAccepted, setConsentAccepted] = useState(false);
  const [submitting, setSubmitting] = useState(false);
  const [feedback, setFeedback] = useState<{ kind: 'success' | 'error'; msg: string } | null>(null);

  function reset() {
    setName('');
    setEmail('');
    setPhone('');
    setLinkedin('');
    setOtherLinks('');
    setNotes('');
    setShareConversation(true);
    setConsentAccepted(false);
    setFeedback(null);
  }

  async function handleSubmit() {
    if (!name.trim() || !email.trim() || !consentAccepted || submitting) return;
    setSubmitting(true);
    setFeedback(null);
    try {
      // Record explicit consent for this job before creating the lead. Reuses
      // the shared per-job visitor token, so if the chat gate already recorded
      // it this is skipped. Best-effort — never blocks leaving the contact.
      try {
        if (!hasJobFitConsent(jobSlug)) {
          await acceptJobFitConsent(jobSlug, getOrCreateJobFitVisitor(jobSlug));
          markJobFitConsent(jobSlug);
        }
      } catch {
        /* consent recording failed — proceed with the lead regardless */
      }
      const others = otherLinks
        .split(/\r?\n|,/)
        .map((s) => s.trim())
        .filter(Boolean);
      const res = await publicClient.post(`/public/jobs/${jobSlug}/leave-contact`, {
        name: name.trim(),
        email: email.trim(),
        phone: phone.trim() || null,
        linkedin: linkedin.trim() || null,
        otherLinks: others,
        // Only send the transcript reference if the candidate consented.
        // The fit score, however, always travels — Fernando 2026-05-06.
        chatSessionToken: shareConversation ? chatSessionToken : null,
        fitScore: latestScore?.overallScore ?? null,
        notes: notes.trim() || null,
        shareConversation,
      });
      if (res.data?.success) {
        setFeedback({ kind: 'success', msg: t('leaveContact.feedback.sent') });
        setTimeout(() => { reset(); onClose(); }, 1800);
      } else {
        setFeedback({ kind: 'error', msg: res.data?.message ?? t('leaveContact.feedback.error') });
      }
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : t('leaveContact.feedback.error');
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
      data-testid="leave-contact-dialog"
    >
      <DialogTitle>{t('leaveContact.title', { jobTitle })}</DialogTitle>
      <DialogContent>
        <Typography variant="body2" color="text.secondary" sx={{ mb: 2 }}>
          {t('leaveContact.subtitle')}
        </Typography>

        {latestScore && (
          <Alert severity="info" sx={{ mb: 2 }} data-testid="leave-contact-fit-preview">
            {t('leaveContact.fitPreview', { score: latestScore.overallScore })}
          </Alert>
        )}

        <Stack spacing={2}>
          <TextField
            label={t('leaveContact.name')}
            value={name}
            onChange={(e) => setName(e.target.value)}
            fullWidth
            required
            inputProps={{ 'data-testid': 'leave-contact-name' }}
          />
          <TextField
            label={t('leaveContact.email')}
            type="email"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            fullWidth
            required
            inputProps={{ 'data-testid': 'leave-contact-email' }}
          />
          <TextField
            label={t('leaveContact.phone')}
            value={phone}
            onChange={(e) => setPhone(e.target.value)}
            fullWidth
            placeholder="+55 11 91234-5678"
          />
          <TextField
            label={t('leaveContact.linkedin')}
            value={linkedin}
            onChange={(e) => setLinkedin(e.target.value)}
            fullWidth
            placeholder="https://linkedin.com/in/your-profile"
          />
          <TextField
            label={t('leaveContact.otherLinks')}
            value={otherLinks}
            onChange={(e) => setOtherLinks(e.target.value)}
            fullWidth
            multiline
            minRows={2}
            placeholder={t('leaveContact.otherLinksPlaceholder')}
            helperText={t('leaveContact.otherLinksHelp')}
          />
          <TextField
            label={t('leaveContact.notes')}
            value={notes}
            onChange={(e) => setNotes(e.target.value)}
            fullWidth
            multiline
            minRows={2}
          />
          <FormControlLabel
            control={
              <Checkbox
                checked={shareConversation}
                onChange={(e) => setShareConversation(e.target.checked)}
                inputProps={{
                  'aria-label': t('leaveContact.shareConversation.label'),
                  // @ts-expect-error MUI's HTMLInputElement attrs don't type data-* but Playwright needs it
                  'data-testid': 'leave-contact-share-conversation',
                }}
              />
            }
            label={
              <Stack spacing={0.25}>
                <Typography variant="body2">{t('leaveContact.shareConversation.label')}</Typography>
                <Typography variant="caption" color="text.secondary">
                  {t('leaveContact.shareConversation.help')}
                </Typography>
              </Stack>
            }
            sx={{ alignItems: 'flex-start', m: 0 }}
          />
          <ConsentChecklist
            checked={consentAccepted}
            onChange={setConsentAccepted}
            testIdPrefix="leave-contact-consent"
          />
          {feedback && (
            <Alert severity={feedback.kind} data-testid="leave-contact-feedback">{feedback.msg}</Alert>
          )}
        </Stack>
      </DialogContent>
      <DialogActions>
        <Button onClick={() => { reset(); onClose(); }} disabled={submitting}>
          {t('leaveContact.cancel')}
        </Button>
        <Button
          onClick={handleSubmit}
          variant="contained"
          disabled={submitting || !name.trim() || !email.trim() || !consentAccepted}
          startIcon={submitting ? <CircularProgress size={16} /> : null}
          data-testid="leave-contact-submit"
        >
          {submitting ? t('leaveContact.submitting') : t('leaveContact.submit')}
        </Button>
      </DialogActions>
    </Dialog>
  );
}
