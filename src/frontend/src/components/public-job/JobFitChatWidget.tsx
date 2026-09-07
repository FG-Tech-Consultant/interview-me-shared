import { useEffect, useRef, useState } from 'react';
import { useTranslation } from 'react-i18next';
import {
  Box,
  Paper,
  Typography,
  TextField,
  Button,
  CircularProgress,
  Stack,
  Chip,
  IconButton,
  Divider,
  useMediaQuery,
  useTheme,
} from '@mui/material';
import SendIcon from '@mui/icons-material/Send';
import SmartToyIcon from '@mui/icons-material/SmartToy';
import PersonIcon from '@mui/icons-material/Person';
import CloseIcon from '@mui/icons-material/Close';
import RemoveIcon from '@mui/icons-material/Remove';
import OpenInFullIcon from '@mui/icons-material/OpenInFull';
import HowToRegIcon from '@mui/icons-material/HowToReg';
import { publicJobApi } from '../../api/publicJobApi';
import type { JobFitChatMessage, JobFitScore } from '../../types/publicJob';
import JobFitScoreBadge from './JobFitScoreBadge';
import LeaveContactDialog from './LeaveContactDialog';
import { ChatConsentGate } from '../chat/ChatConsentGate';
import { acceptJobFitConsent } from '../../api/legalApi';
import { getOrCreateJobFitVisitor, hasJobFitConsent, markJobFitConsent } from '../../utils/jobfitConsent';

interface Props {
  slug: string;
  jobTitle: string;
  companyName?: string;
  /** Wave 27 — custom AI agent name from Company.agentName. */
  agentName?: string | null;
  /** Wave 27 — Company.brandColor used for header bar accent. */
  brandColor?: string | null;
  open: boolean;
  onClose: () => void;
  onScoreUpdate?: (score: JobFitScore | null) => void;
}

/**
 * Floating chat widget mirroring the candidate-side ChatPanel pattern. No
 * visitor identification gate — anyone can interview the vacancy. The
 * "Deixar meu contato" button at the bottom turns the conversation into a
 * recruiter-facing lead with the latest fit score attached.
 *
 * Bug-fix 2026-05-09: header now exposes BOTH a minimize and a close button.
 * Minimizing collapses the body to a header-only bar pinned bottom-right;
 * clicking the bar restores the panel. Closing fully unmounts the widget but
 * persists chat history in sessionStorage (per-slug key) so re-opening from
 * the CTA restores the same conversation within the same browser tab.
 */
const STORAGE_KEY = (slug: string) => `jobFitChat:${slug}`;

interface PersistedState {
  messages: JobFitChatMessage[];
  sessionToken: string | null;
  latestScore: JobFitScore | null;
}

function loadPersisted(slug: string): PersistedState {
  try {
    const raw = sessionStorage.getItem(STORAGE_KEY(slug));
    if (!raw) return { messages: [], sessionToken: null, latestScore: null };
    const parsed = JSON.parse(raw) as PersistedState;
    return {
      messages: Array.isArray(parsed.messages) ? parsed.messages : [],
      sessionToken: parsed.sessionToken ?? null,
      latestScore: parsed.latestScore ?? null,
    };
  } catch {
    return { messages: [], sessionToken: null, latestScore: null };
  }
}

function savePersisted(slug: string, state: PersistedState) {
  try {
    sessionStorage.setItem(STORAGE_KEY(slug), JSON.stringify(state));
  } catch {
    // sessionStorage unavailable — non-fatal, history just won't survive close.
  }
}

export default function JobFitChatWidget({
  slug,
  jobTitle,
  companyName,
  agentName,
  brandColor,
  open,
  onClose,
  onScoreUpdate,
}: Props) {
  const { t } = useTranslation('public-job');
  const theme = useTheme();
  const isMobile = useMediaQuery(theme.breakpoints.down('sm'));

  const initial = loadPersisted(slug);
  const [messages, setMessages] = useState<JobFitChatMessage[]>(initial.messages);
  const [input, setInput] = useState('');
  const [sessionToken, setSessionToken] = useState<string | null>(initial.sessionToken);
  const [loading, setLoading] = useState(false);
  const [latestScore, setLatestScore] = useState<JobFitScore | null>(initial.latestScore);
  const [error, setError] = useState<string | null>(null);
  const [contactOpen, setContactOpen] = useState(false);
  const [minimized, setMinimized] = useState(false);
  const [visitorToken] = useState(() => getOrCreateJobFitVisitor(slug));
  const [consented, setConsented] = useState<boolean>(() => hasJobFitConsent(slug));
  const endRef = useRef<HTMLDivElement>(null);

  const handleConsent = () => {
    setConsented(true);
    markJobFitConsent(slug);
  };

  useEffect(() => {
    if (!minimized) endRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages, loading, minimized]);

  // Persist conversation state so closing+reopening (same tab) keeps history.
  useEffect(() => {
    savePersisted(slug, { messages, sessionToken, latestScore });
  }, [slug, messages, sessionToken, latestScore]);

  // Reset minimized whenever the parent re-opens the widget.
  useEffect(() => {
    if (open) setMinimized(false);
  }, [open]);

  const quickPrompts: { key: string; text: string }[] = [
    { key: 'role', text: t('chat.quickPrompts.role', { jobTitle }) },
    { key: 'company', text: t('chat.quickPrompts.company', { companyName: companyName ?? t('chat.thisCompany') }) },
    { key: 'fit', text: t('chat.quickPrompts.fit') },
  ];

  async function sendMessage(text: string) {
    if (!text.trim() || loading) return;
    if (!consented) return; // Spec 040 — must accept the consent gate first
    setError(null);
    const userMsg: JobFitChatMessage = {
      id: `u-${Date.now()}`,
      role: 'user',
      content: text,
      timestamp: Date.now(),
    };
    setMessages((m) => [...m, userMsg]);
    setInput('');
    setLoading(true);
    try {
      const res = await publicJobApi.jobFitChat(slug, { message: text, sessionToken, visitorToken });
      const assistantMsg: JobFitChatMessage = {
        id: `a-${Date.now()}`,
        role: 'assistant',
        content: res.message,
        timestamp: Date.now(),
      };
      setMessages((m) => [...m, assistantMsg]);
      if (res.sessionToken) setSessionToken(res.sessionToken);
      if (res.fitScore) {
        setLatestScore(res.fitScore);
        onScoreUpdate?.(res.fitScore);
      }
    } catch (err: unknown) {
      const msg = err instanceof Error ? err.message : t('chat.error');
      setError(msg);
    } finally {
      setLoading(false);
    }
  }

  const handleSend = () => sendMessage(input);
  const handleMinimize = () => setMinimized(true);
  const handleRestore = () => setMinimized(false);
  const isEmpty = messages.length === 0 && !loading;

  if (!open) return null;

  const headerTitle = agentName
    ? t('chat.titleWithAgent', { agentName, defaultValue: `Talk to ${agentName}` })
    : t('chat.title', { jobTitle });

  // Minimized rail: only the header bar stays pinned bottom-right with a badge
  // hint so the user remembers the chat is still alive in this session.
  if (minimized) {
    return (
      <>
        <Paper
          elevation={6}
          sx={{
            position: 'fixed',
            bottom: isMobile ? 8 : 24,
            right: isMobile ? 8 : 24,
            width: isMobile ? 'calc(100% - 16px)' : 320,
            display: 'flex',
            flexDirection: 'column',
            borderRadius: 2,
            overflow: 'hidden',
            zIndex: 1300,
          }}
          data-testid="job-fit-chat-widget-minimized"
        >
          <Stack
            direction="row"
            alignItems="center"
            justifyContent="space-between"
            sx={{
              px: 2,
              py: 1.25,
              bgcolor: brandColor || 'primary.main',
              color: 'primary.contrastText',
              cursor: 'pointer',
            }}
            onClick={handleRestore}
            data-testid="job-fit-chat-widget-minimized-bar"
          >
            <Stack direction="row" alignItems="center" spacing={1} sx={{ minWidth: 0 }}>
              <SmartToyIcon fontSize="small" />
              <Box sx={{ minWidth: 0 }}>
                <Typography variant="subtitle2" fontWeight={600} noWrap>
                  {t('chat.minimizedBadge', { defaultValue: 'Job Fit Copilot' })}
                </Typography>
                <Typography variant="caption" sx={{ opacity: 0.9 }} noWrap>
                  {headerTitle}
                </Typography>
              </Box>
            </Stack>
            <Stack direction="row" spacing={0.5}>
              <IconButton
                size="small"
                onClick={(e) => {
                  e.stopPropagation();
                  handleRestore();
                }}
                sx={{ color: 'inherit' }}
                aria-label={t('chat.restoreAriaLabel', { defaultValue: 'Restore chat' })}
                data-testid="chat-widget-restore"
              >
                <OpenInFullIcon fontSize="small" />
              </IconButton>
              <IconButton
                size="small"
                onClick={(e) => {
                  e.stopPropagation();
                  onClose();
                }}
                sx={{ color: 'inherit' }}
                aria-label={t('chat.closeAriaLabel', { defaultValue: 'Close chat' })}
                data-testid="chat-widget-close"
              >
                <CloseIcon fontSize="small" />
              </IconButton>
            </Stack>
          </Stack>
        </Paper>
      </>
    );
  }

  return (
    <>
      <Paper
        elevation={8}
        sx={{
          position: 'fixed',
          bottom: isMobile ? 0 : 24,
          right: isMobile ? 0 : 24,
          ...(isMobile && { top: 0, left: 0 }),
          width: isMobile ? '100%' : 420,
          height: isMobile ? '100%' : 560,
          display: 'flex',
          flexDirection: 'column',
          borderRadius: isMobile ? 0 : 2,
          overflow: 'hidden',
          zIndex: 1300,
        }}
        data-testid="job-fit-chat-widget"
      >
        <Stack
          direction="row"
          alignItems="center"
          justifyContent="space-between"
          sx={{
            px: 2,
            py: 1.25,
            bgcolor: brandColor || 'primary.main',
            color: 'primary.contrastText',
          }}
          data-testid={agentName ? 'job-fit-chat-widget-named-header' : 'job-fit-chat-widget-default-header'}
        >
          <Stack direction="row" alignItems="center" spacing={1} sx={{ minWidth: 0 }}>
            <SmartToyIcon fontSize="small" />
            <Typography variant="subtitle2" fontWeight={600} noWrap>
              {headerTitle}
            </Typography>
          </Stack>
          <Stack direction="row" spacing={0.5}>
            <IconButton
              size="small"
              onClick={handleMinimize}
              sx={{ color: 'inherit' }}
              aria-label={t('chat.minimizeAriaLabel', { defaultValue: 'Minimize chat' })}
              data-testid="chat-widget-minimize"
            >
              <RemoveIcon fontSize="small" />
            </IconButton>
            <IconButton
              size="small"
              onClick={onClose}
              sx={{ color: 'inherit' }}
              aria-label={t('chat.closeAriaLabel', { defaultValue: 'Close chat' })}
              data-testid="chat-widget-close"
            >
              <CloseIcon fontSize="small" />
            </IconButton>
          </Stack>
        </Stack>

        {latestScore && (
          <Box sx={{ p: 1.5, borderBottom: '1px solid', borderColor: 'divider' }}>
            <JobFitScoreBadge score={latestScore} />
          </Box>
        )}

        <Box
          sx={{
            flex: 1,
            overflowY: 'auto',
            bgcolor: 'background.default',
            p: 1.5,
          }}
          data-testid="job-fit-chat-messages"
        >
          {isEmpty && consented && (
            <Stack
              direction="row"
              spacing={0.75}
              flexWrap="wrap"
              useFlexGap
              sx={{ mb: 1.5 }}
              data-testid="job-fit-chat-quick-prompts"
            >
              {quickPrompts.map((p) => (
                <Chip
                  key={p.key}
                  label={p.text}
                  size="small"
                  variant="outlined"
                  clickable
                  onClick={() => sendMessage(p.text)}
                  data-testid={`job-fit-chat-quick-${p.key}`}
                />
              ))}
            </Stack>
          )}

          {messages.map((m) => (
            <Stack
              key={m.id}
              direction={m.role === 'user' ? 'row-reverse' : 'row'}
              spacing={1}
              sx={{ mb: 1.5, alignItems: 'flex-start' }}
            >
              <Box
                sx={{
                  width: 24,
                  height: 24,
                  borderRadius: '50%',
                  bgcolor: m.role === 'user' ? 'primary.main' : 'action.selected',
                  color: m.role === 'user' ? 'primary.contrastText' : 'text.primary',
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'center',
                  flexShrink: 0,
                }}
              >
                {m.role === 'user' ? <PersonIcon sx={{ fontSize: 14 }} /> : <SmartToyIcon sx={{ fontSize: 14 }} />}
              </Box>
              <Paper
                elevation={0}
                sx={{
                  p: 1.25,
                  maxWidth: '78%',
                  bgcolor: m.role === 'user' ? 'primary.light' : 'background.paper',
                  color: m.role === 'user' ? 'primary.contrastText' : 'text.primary',
                  border: m.role === 'assistant' ? '1px solid' : 'none',
                  borderColor: 'divider',
                }}
              >
                <Typography variant="body2" sx={{ whiteSpace: 'pre-wrap' }}>{m.content}</Typography>
              </Paper>
            </Stack>
          ))}
          {loading && (
            <Stack direction="row" spacing={1} sx={{ alignItems: 'center', mt: 0.5 }}>
              <CircularProgress size={14} />
              <Typography variant="caption" color="text.secondary">
                {agentName
                  ? t('chat.thinkingNamed', { agentName, defaultValue: `${agentName} is thinking...` })
                  : t('chat.thinking')}
              </Typography>
            </Stack>
          )}
          {!consented && (
            <ChatConsentGate
              onProceed={() => acceptJobFitConsent(slug, visitorToken)}
              onAccepted={handleConsent}
            />
          )}
          <div ref={endRef} />
        </Box>

        {error && (
          <Typography variant="caption" color="error" sx={{ display: 'block', px: 1.5, py: 0.5 }}>
            {error}
          </Typography>
        )}

        <Divider />

        <Stack direction="row" spacing={1} sx={{ p: 1.25 }}>
          <TextField
            fullWidth
            size="small"
            placeholder={
              consented
                ? t('chat.placeholder')
                : t('chat.consentLocked', { defaultValue: 'Accept to start chatting…' })
            }
            value={input}
            onChange={(e) => setInput(e.target.value)}
            onKeyDown={(e) => {
              if (e.key === 'Enter' && !e.shiftKey) {
                e.preventDefault();
                handleSend();
              }
            }}
            disabled={loading || !consented}
            inputProps={{ 'data-testid': 'job-fit-chat-input' }}
          />
          <Button
            variant="contained"
            onClick={handleSend}
            disabled={loading || !consented || input.trim().length === 0}
            startIcon={<SendIcon />}
            data-testid="job-fit-chat-send"
          >
            {t('chat.send')}
          </Button>
        </Stack>

        <Box sx={{ px: 1.25, pb: 1.25 }}>
          <Button
            fullWidth
            variant="outlined"
            color="primary"
            size="small"
            startIcon={<HowToRegIcon />}
            onClick={() => setContactOpen(true)}
            data-testid="job-fit-leave-contact-button"
          >
            {t('leaveContact.openCta')}
          </Button>
        </Box>
      </Paper>

      <LeaveContactDialog
        open={contactOpen}
        jobSlug={slug}
        jobTitle={jobTitle}
        chatSessionToken={sessionToken}
        latestScore={latestScore}
        onClose={() => setContactOpen(false)}
      />
    </>
  );
}
