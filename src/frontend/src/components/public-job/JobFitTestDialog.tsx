import { useEffect, useMemo, useState } from 'react';
import axios from 'axios';
import { attachUiLocale } from '../../api/uiLocale';
import { Link as RouterLink } from 'react-router-dom';
import { useTranslation } from 'react-i18next';
import {
  Alert,
  Box,
  Button,
  Chip,
  CircularProgress,
  Dialog,
  DialogActions,
  DialogContent,
  DialogTitle,
  Divider,
  IconButton,
  Stack,
  Step,
  StepLabel,
  Stepper,
  TextField,
  Typography,
} from '@mui/material';
import CloseIcon from '@mui/icons-material/Close';
import LoginIcon from '@mui/icons-material/Login';
import HowToRegIcon from '@mui/icons-material/HowToReg';
import AutoAwesomeIcon from '@mui/icons-material/AutoAwesome';
import EditNoteIcon from '@mui/icons-material/EditNote';
import { publicJobApi } from '../../api/publicJobApi';
import { acceptJobFitConsent } from '../../api/legalApi';
import { getOrCreateJobFitVisitor, hasJobFitConsent, markJobFitConsent } from '../../utils/jobfitConsent';
import ConsentChecklist from '../common/ConsentChecklist';
import type { JobFitScore } from '../../types/publicJob';
import JobFitScoreBadge from './JobFitScoreBadge';

const RESULT_AUTO_CLOSE_MS = 1500;

interface Props {
  open: boolean;
  onClose: () => void;
  slug: string;
  jobTitle?: string;
  onScoreUpdate?: (score: JobFitScore | null) => void;
}

type AuthState = 'unknown' | 'anonymous' | 'authed-candidate' | 'authed-other';

type View =
  | 'choose'        // anonymous landing: login / register / continue-anonymous
  | 'choose-authed' // authed-candidate landing: instant-from-profile / customize
  | 'stepper'       // anonymous (or authed override) — collect skills/exp/summary
  | 'computing'
  | 'result'
  | 'error-no-score';

const softAuthClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: { 'Content-Type': 'application/json' },
});
attachUiLocale(softAuthClient);

const STEP_KEYS = ['skills', 'experience', 'summary'] as const;

export default function JobFitTestDialog({ open, onClose, slug, jobTitle, onScoreUpdate }: Props) {
  const { t } = useTranslation('public-job');
  const [authState, setAuthState] = useState<AuthState>('unknown');
  const [view, setView] = useState<View>('choose');
  const [stepIdx, setStepIdx] = useState(0);

  const [skillsInput, setSkillsInput] = useState('');
  const [yearsInput, setYearsInput] = useState('');
  const [roleInput, setRoleInput] = useState('');
  const [summaryInput, setSummaryInput] = useState('');

  const [score, setScore] = useState<JobFitScore | null>(null);
  const [errorKey, setErrorKey] = useState<string | null>(null);
  // Consent on the final step — the anonymous fit sends the visitor's inputs
  // to the LLM, so proceeding requires accepting Privacy + Terms + AI (one box).
  const [consentAccepted, setConsentAccepted] = useState(false);
  // Spec 040 — shared with the JobFit chat widget so consent recorded here
  // (or there) unlocks the gated /chat endpoint for both in this session.
  const [visitorToken] = useState(() => getOrCreateJobFitVisitor(slug));

  const applyParam = `?applyTo=${encodeURIComponent(slug)}`;

  useEffect(() => {
    if (!open) return;
    const token = localStorage.getItem('token');
    if (!token) {
      setAuthState('anonymous');
      setView('choose');
      return;
    }
    let cancelled = false;
    softAuthClient
      .get<{ role: string }>('/auth/me', { headers: { Authorization: `Bearer ${token}` } })
      .then((res) => {
        if (cancelled) return;
        if (res.data.role === 'USER') {
          setAuthState('authed-candidate');
          setView('choose-authed');
        } else {
          setAuthState('authed-other');
          // Other roles (COMPANY_ADMIN, ADMIN) — close on open since the
          // host banner shouldn't have rendered for them anyway.
          onClose();
        }
      })
      .catch(() => {
        if (cancelled) return;
        setAuthState('anonymous');
        setView('choose');
      });
    return () => { cancelled = true; };
    // onClose is intentionally omitted: the parent banner recreates this
    // callback on every render, and including it would re-fire this effect
    // mid-flow (post-score) and snap view back to 'choose', destroying the
    // 'result' state and preventing auto-close. The captured onClose ref is
    // safe to use later — it always dispatches setDialogOpen(false).
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open]);

  // Reset transient state every time the dialog opens.
  useEffect(() => {
    if (!open) return;
    setStepIdx(0);
    setScore(null);
    setErrorKey(null);
    setConsentAccepted(false);
  }, [open]);

  // Auto-close after a successful score so the host banner can take over with
  // bucket-conditional CTAs. The brief result view (~1.5s) gives the user a
  // moment to register that the score landed; then we hand off to the banner.
  // onClose is intentionally omitted from deps for the same reason as the
  // auth-state effect above — parent recreates the callback every render and
  // including it would constantly reset the timer.
  useEffect(() => {
    if (view !== 'result') return;
    const timer = setTimeout(onClose, RESULT_AUTO_CLOSE_MS);
    return () => clearTimeout(timer);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [view]);

  const skillsList = useMemo(
    () => skillsInput.split(/[,\n]/).map((s) => s.trim()).filter(Boolean),
    [skillsInput],
  );

  const canAdvance = (idx: number): boolean => {
    if (idx === 0) return skillsList.length > 0;
    return true; // experience + summary are optional
  };

  async function runProfileFit() {
    setErrorKey(null);
    setView('computing');
    try {
      const res = await publicJobApi.fitFromProfile(slug);
      if (res.fitScore) {
        setScore(res.fitScore);
        onScoreUpdate?.(res.fitScore);
        setView('result');
      } else if (res.source === 'NO_PROFILE') {
        // Bug-fix 2026-05-09 — backend now returns 200 + Source.NO_PROFILE
        // instead of 422 with empty body. Show the actionable "complete
        // your profile" copy with a CTA to /profile.
        setErrorKey('fitFromProfile.noProfile');
        setView('error-no-score');
      } else if (res.source === 'DEGRADED_CHAT') {
        // Spec 038 — LLM unavailable; backend gracefully fell back. Show a
        // distinct copy ("temporarily unavailable, try again") so the user
        // knows it's a transient infra hiccup, not a profile or auth issue.
        setErrorKey('fitFromProfile.degraded');
        setView('error-no-score');
      } else {
        setErrorKey('fitFromProfile.noScore');
        setView('error-no-score');
      }
    } catch (err: unknown) {
      const status = (err as { response?: { status?: number } })?.response?.status;
      // 422 kept as a defensive fallback for older backends that haven't
      // shipped the NO_PROFILE source yet (rolling deploy, cached SPA).
      if (status === 422) setErrorKey('fitFromProfile.noProfile');
      else if (status === 401) setErrorKey('fitFromProfile.expired');
      else setErrorKey('fitFromProfile.error');
      setView('error-no-score');
    }
  }

  async function runAnonymousFit() {
    setErrorKey(null);
    setView('computing');
    const message = buildFitMessage({
      skills: skillsList,
      years: yearsInput.trim(),
      role: roleInput.trim(),
      summary: summaryInput.trim(),
      jobTitle,
    });
    try {
      // Spec 040 — record explicit consent before the gated /chat call. The
      // disclaimer is shown on the final step, so the "Calculate" click is the
      // informed proceed. Idempotent per visitor token.
      if (!hasJobFitConsent(slug)) {
        await acceptJobFitConsent(slug, visitorToken);
        markJobFitConsent(slug);
      }
      const res = await publicJobApi.jobFitChat(slug, { message, visitorToken });
      if (res.fitScore) {
        setScore(res.fitScore);
        onScoreUpdate?.(res.fitScore);
        setView('result');
      } else {
        setErrorKey('fitTest.error.noScore');
        setView('error-no-score');
      }
    } catch {
      setErrorKey('fitTest.error.network');
      setView('error-no-score');
    }
  }

  function handleClose() {
    if (view === 'computing') return; // don't close mid-request
    onClose();
  }

  return (
    <Dialog
      open={open}
      onClose={handleClose}
      fullWidth
      maxWidth="sm"
      data-testid="job-fit-test-dialog"
      aria-labelledby="job-fit-test-dialog-title"
    >
      <DialogTitle id="job-fit-test-dialog-title" sx={{ pr: 6 }}>
        {t('fitTest.title')}
        <IconButton
          aria-label={t('fitTest.close')}
          onClick={handleClose}
          disabled={view === 'computing'}
          sx={{ position: 'absolute', right: 8, top: 8 }}
        >
          <CloseIcon />
        </IconButton>
      </DialogTitle>

      <DialogContent dividers>
        {view === 'choose' && (
          <Stack spacing={2} data-testid="job-fit-test-choose-anonymous">
            <Typography variant="body2" color="text.secondary">
              {t('fitTest.chooseSubtitle')}
            </Typography>
            <RouterLink to={`/login${applyParam}`} style={{ textDecoration: 'none' }}>
              <Button
                fullWidth
                variant="outlined"
                size="large"
                startIcon={<LoginIcon />}
                data-testid="job-fit-test-login"
              >
                {t('fitTest.haveAccount')}
              </Button>
            </RouterLink>
            <RouterLink to={`/register${applyParam}`} style={{ textDecoration: 'none' }}>
              <Button
                fullWidth
                variant="outlined"
                size="large"
                startIcon={<HowToRegIcon />}
                data-testid="job-fit-test-register"
              >
                {t('fitTest.createAccount')}
              </Button>
            </RouterLink>
            <Divider>{t('fitTest.or')}</Divider>
            <Button
              fullWidth
              variant="contained"
              size="large"
              startIcon={<EditNoteIcon />}
              onClick={() => setView('stepper')}
              data-testid="job-fit-test-anonymous"
            >
              {t('fitTest.anonymousFit')}
            </Button>
            <Typography variant="caption" color="text.secondary" sx={{ textAlign: 'center' }}>
              {t('fitTest.anonymousHint')}
            </Typography>
          </Stack>
        )}

        {view === 'choose-authed' && (
          <Stack spacing={2} data-testid="job-fit-test-choose-authed">
            <Typography variant="body2" color="text.secondary">
              {t('fitTest.chooseAuthedSubtitle')}
            </Typography>
            <Button
              fullWidth
              variant="contained"
              size="large"
              startIcon={<AutoAwesomeIcon />}
              onClick={runProfileFit}
              data-testid="job-fit-test-from-profile"
            >
              {t('fitTest.fromProfile')}
            </Button>
            <Button
              fullWidth
              variant="outlined"
              size="large"
              startIcon={<EditNoteIcon />}
              onClick={() => setView('stepper')}
              data-testid="job-fit-test-customize"
            >
              {t('fitTest.customize')}
            </Button>
          </Stack>
        )}

        {view === 'stepper' && (
          <Box data-testid="job-fit-test-stepper">
            <Stepper activeStep={stepIdx} alternativeLabel sx={{ mb: 3 }}>
              {STEP_KEYS.map((key) => (
                <Step key={key}>
                  <StepLabel>{t(`fitTest.steps.${key}.label`)}</StepLabel>
                </Step>
              ))}
            </Stepper>

            {stepIdx === 0 && (
              <Stack spacing={1.5}>
                <Typography variant="subtitle1" fontWeight={700}>
                  {t('fitTest.steps.skills.title')}
                </Typography>
                <Typography variant="body2" color="text.secondary">
                  {t('fitTest.steps.skills.help')}
                </Typography>
                <TextField
                  multiline
                  minRows={2}
                  maxRows={5}
                  placeholder={t('fitTest.steps.skills.placeholder')}
                  value={skillsInput}
                  onChange={(e) => setSkillsInput(e.target.value)}
                  inputProps={{ 'data-testid': 'job-fit-test-skills-input' }}
                  fullWidth
                  autoFocus
                />
                {skillsList.length > 0 && (
                  <Stack direction="row" spacing={0.5} flexWrap="wrap" useFlexGap>
                    {skillsList.map((s) => (
                      <Chip key={s} label={s} size="small" />
                    ))}
                  </Stack>
                )}
              </Stack>
            )}

            {stepIdx === 1 && (
              <Stack spacing={2}>
                <Typography variant="subtitle1" fontWeight={700}>
                  {t('fitTest.steps.experience.title')}
                </Typography>
                <Typography variant="body2" color="text.secondary">
                  {t('fitTest.steps.experience.help')}
                </Typography>
                <TextField
                  type="number"
                  label={t('fitTest.steps.experience.years')}
                  value={yearsInput}
                  onChange={(e) => setYearsInput(e.target.value)}
                  inputProps={{ min: 0, max: 60, 'data-testid': 'job-fit-test-years-input' }}
                  fullWidth
                />
                <TextField
                  label={t('fitTest.steps.experience.role')}
                  value={roleInput}
                  onChange={(e) => setRoleInput(e.target.value)}
                  inputProps={{ maxLength: 120, 'data-testid': 'job-fit-test-role-input' }}
                  fullWidth
                />
              </Stack>
            )}

            {stepIdx === 2 && (
              <Stack spacing={1.5}>
                <Typography variant="subtitle1" fontWeight={700}>
                  {t('fitTest.steps.summary.title')}
                </Typography>
                <Typography variant="body2" color="text.secondary">
                  {t('fitTest.steps.summary.help')}
                </Typography>
                <TextField
                  multiline
                  minRows={3}
                  maxRows={8}
                  placeholder={t('fitTest.steps.summary.placeholder')}
                  value={summaryInput}
                  onChange={(e) => setSummaryInput(e.target.value)}
                  inputProps={{ maxLength: 800, 'data-testid': 'job-fit-test-summary-input' }}
                  fullWidth
                />
                <Typography variant="caption" color="text.secondary" sx={{ textAlign: 'right' }}>
                  {summaryInput.length}/800
                </Typography>
                {/* Spec 040 — informed consent: the granular checklist gates the
                    Calculate action, which records ANON_CHAT consent on click. */}
                <ConsentChecklist
                  checked={consentAccepted}
                  onChange={setConsentAccepted}
                  showAiDisclaimer
                  testIdPrefix="job-fit-test-consent"
                />
              </Stack>
            )}
          </Box>
        )}

        {view === 'computing' && (
          <Stack spacing={2} alignItems="center" sx={{ py: 4 }} data-testid="job-fit-test-computing">
            <CircularProgress />
            <Typography variant="body2" color="text.secondary">
              {t('fitTest.computing')}
            </Typography>
          </Stack>
        )}

        {view === 'result' && score && (
          <Stack spacing={2} data-testid="job-fit-test-result">
            <JobFitScoreBadge score={score} />
            <Typography
              variant="caption"
              color="text.secondary"
              sx={{ textAlign: 'center' }}
              data-testid="job-fit-test-auto-close-hint"
            >
              {t('fitTest.scoreCalculated')}
            </Typography>
          </Stack>
        )}

        {view === 'error-no-score' && (
          <Stack spacing={2} data-testid="job-fit-test-error">
            <Alert severity="warning">
              {errorKey ? t(errorKey) : t('fitTest.error.generic')}
            </Alert>
            {errorKey === 'fitFromProfile.noProfile' && (
              <RouterLink to="/profile" style={{ textDecoration: 'none' }}>
                <Button
                  fullWidth
                  variant="contained"
                  startIcon={<EditNoteIcon />}
                  data-testid="job-fit-test-go-profile"
                >
                  {t('fitFromProfile.completeProfileCta')}
                </Button>
              </RouterLink>
            )}
            <Button
              variant="outlined"
              onClick={() => {
                setErrorKey(null);
                setView(authState === 'authed-candidate' ? 'choose-authed' : 'choose');
              }}
            >
              {t('fitTest.error.back')}
            </Button>
          </Stack>
        )}
      </DialogContent>

      {view === 'stepper' && (
        <DialogActions sx={{ justifyContent: 'space-between', px: 3, py: 2 }}>
          <Button
            onClick={() => {
              if (stepIdx === 0) {
                setView(authState === 'authed-candidate' ? 'choose-authed' : 'choose');
              } else {
                setStepIdx(stepIdx - 1);
              }
            }}
          >
            {t('fitTest.back')}
          </Button>
          {stepIdx < STEP_KEYS.length - 1 ? (
            <Button
              variant="contained"
              disabled={!canAdvance(stepIdx)}
              onClick={() => setStepIdx(stepIdx + 1)}
              data-testid="job-fit-test-next"
            >
              {t('fitTest.next')}
            </Button>
          ) : (
            <Button
              variant="contained"
              disabled={!canAdvance(0) || !consentAccepted}
              startIcon={<AutoAwesomeIcon />}
              onClick={runAnonymousFit}
              data-testid="job-fit-test-calculate"
            >
              {t('fitTest.calculate')}
            </Button>
          )}
        </DialogActions>
      )}
    </Dialog>
  );
}

interface FitPromptInputs {
  skills: string[];
  years: string;
  role: string;
  summary: string;
  jobTitle?: string;
}

function buildFitMessage(inputs: FitPromptInputs): string {
  const lines: string[] = [];
  if (inputs.jobTitle) lines.push(`Evaluating fit for the role: ${inputs.jobTitle}.`);
  lines.push(`Skills I have: ${inputs.skills.join(', ')}.`);
  if (inputs.years) lines.push(`Years of experience: ${inputs.years}.`);
  if (inputs.role) lines.push(`Current/most recent role: ${inputs.role}.`);
  if (inputs.summary) lines.push(`About me: ${inputs.summary}`);
  lines.push('Please compute and return my fit score for this job.');
  return lines.join('\n');
}
