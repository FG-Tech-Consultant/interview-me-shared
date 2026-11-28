import React, { useEffect, useMemo, useState } from 'react';
import {
  Dialog,
  DialogTitle,
  DialogContent,
  DialogActions,
  IconButton,
  Box,
  Button,
  Stack,
  TextField,
  Typography,
  Alert,
  ToggleButton,
  ToggleButtonGroup,
  CircularProgress,
} from '@mui/material';
import CloseIcon from '@mui/icons-material/Close';
import ContentCopyIcon from '@mui/icons-material/ContentCopy';
import RefreshIcon from '@mui/icons-material/Refresh';
import { useTranslation } from 'react-i18next';
import { normalizeLocale, type UiLocale } from '../../constants/locales';
import apiClient from '../../api/client';

// Sent as `language` to POST .../linkedin-post-draft (backend enum: en | pt-BR | es | bilingual).
type DraftLanguage = UiLocale | 'bilingual';

interface Props {
  open: boolean;
  onClose: () => void;
  jobId: number;
  jobTitle: string;
  /** Public canonical URL of the job posting — auto-filled, read-only. */
  jobUrl: string;
  /** Default contact email (recruiter's login email). */
  defaultContactEmail: string;
}

/**
 * Wave 36 / Spec 034 — LinkedIn post draft generator dialog.
 *
 * Recruiter inputs contact email, picks tone / length / language, clicks
 * Generate. Backend returns draft text, copy-paste ready. Costs 2 coins.
 */
const LinkedInPostDraftDialog: React.FC<Props> = ({
  open,
  onClose,
  jobId,
  jobTitle,
  jobUrl,
  defaultContactEmail,
}) => {
  const { t, i18n } = useTranslation('linkedinDraft');
  // Default the AI draft language to the user's UI locale so PT-BR recruiters
  // don't have to re-toggle every time. Bilingual stays opt-in.
  const initialLanguage: DraftLanguage = normalizeLocale(i18n.language);
  const [contactEmail, setContactEmail] = useState(defaultContactEmail);
  const [tone, setTone] = useState<'professional' | 'casual' | 'direct'>('professional');
  const [lengthTarget, setLengthTarget] = useState<'80' | '150' | '250'>('150');
  const [language, setLanguage] = useState<DraftLanguage>(initialLanguage);
  const [draft, setDraft] = useState('');
  const [generating, setGenerating] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);

  useEffect(() => {
    if (open) {
      setContactEmail(defaultContactEmail);
      setLanguage(normalizeLocale(i18n.language));
      setDraft('');
      setError(null);
      setCopied(false);
    }
    // i18n.language is intentionally read at open-time only.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, defaultContactEmail]);

  const canGenerate = useMemo(
    () =>
      Boolean(contactEmail.trim()) &&
      /^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(contactEmail.trim()) &&
      Boolean(jobUrl.trim()) &&
      !generating,
    [contactEmail, jobUrl, generating],
  );

  const handleGenerate = async () => {
    if (!canGenerate) return;
    setGenerating(true);
    setError(null);
    setCopied(false);
    try {
      const { data } = await apiClient.post(`v1/jobs/${jobId}/ai/linkedin-post-draft`, {
        contactEmail: contactEmail.trim(),
        jobUrl: jobUrl.trim(),
        tone,
        lengthTarget,
        language,
      });
      setDraft(data.draft || '');
    } catch (e: unknown) {
      const err = e as { response?: { data?: { message?: string }; status?: number } };
      const message =
        err?.response?.status === 402
          ? t('errorInsufficientBalance', {
              defaultValue: 'Not enough coins. Please top up your wallet.',
            })
          : err?.response?.data?.message ||
            t('errorGeneric', { defaultValue: 'Failed to generate draft. Please try again.' });
      setError(message);
    } finally {
      setGenerating(false);
    }
  };

  const handleCopy = async () => {
    if (!draft) return;
    await navigator.clipboard.writeText(draft);
    setCopied(true);
    setTimeout(() => setCopied(false), 1800);
  };

  return (
    <Dialog
      open={open}
      onClose={onClose}
      maxWidth="md"
      fullWidth
      data-testid="linkedin-post-draft-dialog"
    >
      <DialogTitle sx={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between' }}>
        <Box>
          <Typography variant="h6">
            {t('title', { defaultValue: 'Generate LinkedIn post draft' })}
          </Typography>
          <Typography variant="caption" color="text.secondary">
            {t('subtitle', {
              defaultValue: '{{jobTitle}} — costs 2 coins per generation',
              jobTitle,
            })}
          </Typography>
        </Box>
        <IconButton onClick={onClose} size="small" aria-label="Close">
          <CloseIcon />
        </IconButton>
      </DialogTitle>

      <DialogContent dividers>
        <Stack spacing={2}>
          {error && (
            <Alert severity="error" data-testid="linkedin-draft-error">
              {error}
            </Alert>
          )}

          <TextField
            label={t('contactEmail', { defaultValue: 'Contact email (will appear in the post)' })}
            type="email"
            value={contactEmail}
            onChange={(e) => setContactEmail(e.target.value)}
            fullWidth
            required
            data-testid="linkedin-draft-contact-email"
          />

          <TextField
            label={t('jobUrl', { defaultValue: 'Job link (auto-filled)' })}
            value={jobUrl}
            InputProps={{ readOnly: true }}
            fullWidth
            data-testid="linkedin-draft-job-url"
          />

          <Box>
            <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 0.5 }}>
              {t('tone.label', { defaultValue: 'Tone' })}
            </Typography>
            <ToggleButtonGroup
              value={tone}
              exclusive
              onChange={(_, v) => v && setTone(v)}
              size="small"
              data-testid="linkedin-draft-tone"
            >
              <ToggleButton value="professional">
                {t('tone.professional', { defaultValue: 'Professional' })}
              </ToggleButton>
              <ToggleButton value="casual">{t('tone.casual', { defaultValue: 'Casual' })}</ToggleButton>
              <ToggleButton value="direct">{t('tone.direct', { defaultValue: 'Direct' })}</ToggleButton>
            </ToggleButtonGroup>
          </Box>

          <Box>
            <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 0.5 }}>
              {t('length.label', { defaultValue: 'Length' })}
            </Typography>
            <ToggleButtonGroup
              value={lengthTarget}
              exclusive
              onChange={(_, v) => v && setLengthTarget(v)}
              size="small"
              data-testid="linkedin-draft-length"
            >
              <ToggleButton value="80">{t('length.short', { defaultValue: 'Short' })}</ToggleButton>
              <ToggleButton value="150">{t('length.standard', { defaultValue: 'Standard' })}</ToggleButton>
              <ToggleButton value="250">{t('length.long', { defaultValue: 'Long' })}</ToggleButton>
            </ToggleButtonGroup>
          </Box>

          <Box>
            <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 0.5 }}>
              {t('language.label', { defaultValue: 'Language' })}
            </Typography>
            <ToggleButtonGroup
              value={language}
              exclusive
              onChange={(_, v) => v && setLanguage(v)}
              size="small"
              data-testid="linkedin-draft-language"
            >
              <ToggleButton value="en">EN</ToggleButton>
              <ToggleButton value="pt-BR">PT-BR</ToggleButton>
              <ToggleButton value="es">ES</ToggleButton>
              <ToggleButton value="bilingual">EN + PT-BR</ToggleButton>
            </ToggleButtonGroup>
          </Box>

          {draft && (
            <TextField
              label={t('draftLabel', { defaultValue: 'Generated draft (editable)' })}
              value={draft}
              onChange={(e) => setDraft(e.target.value)}
              multiline
              rows={10}
              fullWidth
              inputProps={{ 'data-testid': 'linkedin-draft-output' }}
            />
          )}

          {copied && (
            <Alert severity="success" sx={{ py: 0 }} data-testid="linkedin-draft-copied">
              {t('copied', { defaultValue: 'Copied to clipboard' })}
            </Alert>
          )}
        </Stack>
      </DialogContent>

      <DialogActions sx={{ px: 3, py: 1.5 }}>
        <Button onClick={onClose} disabled={generating} data-testid="linkedin-draft-cancel">
          {t('close', { defaultValue: 'Close' })}
        </Button>
        {draft && (
          <Button
            onClick={handleCopy}
            startIcon={<ContentCopyIcon />}
            data-testid="linkedin-draft-copy"
          >
            {t('copy', { defaultValue: 'Copy' })}
          </Button>
        )}
        <Button
          variant="contained"
          color="primary"
          onClick={handleGenerate}
          disabled={!canGenerate}
          startIcon={generating ? <CircularProgress size={16} /> : draft ? <RefreshIcon /> : null}
          data-testid="linkedin-draft-generate"
        >
          {generating
            ? t('generating', { defaultValue: 'Generating…' })
            : draft
            ? t('regenerate', { defaultValue: 'Regenerate (2 coins)' })
            : t('generate', { defaultValue: 'Generate (2 coins)' })}
        </Button>
      </DialogActions>
    </Dialog>
  );
};

export default LinkedInPostDraftDialog;
