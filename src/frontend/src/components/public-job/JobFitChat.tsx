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
} from '@mui/material';
import SendIcon from '@mui/icons-material/Send';
import SmartToyIcon from '@mui/icons-material/SmartToy';
import PersonIcon from '@mui/icons-material/Person';
import { publicJobApi } from '../../api/publicJobApi';
import type { JobFitChatMessage, JobFitScore } from '../../types/publicJob';
import JobFitScoreBadge from './JobFitScoreBadge';
import ChatConsentNotice from '../common/ChatConsentNotice';

interface Props {
  slug: string;
  jobTitle: string;
  companyName?: string;
  onScoreUpdate?: (score: JobFitScore | null) => void;
}

export default function JobFitChat({ slug, jobTitle, companyName, onScoreUpdate }: Props) {
  const { t } = useTranslation('public-job');
  const [messages, setMessages] = useState<JobFitChatMessage[]>([]);
  const [input, setInput] = useState('');
  const [sessionToken, setSessionToken] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);
  const [latestScore, setLatestScore] = useState<JobFitScore | null>(null);
  const [error, setError] = useState<string | null>(null);
  const endRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    endRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages, loading]);

  const quickPrompts: { key: string; text: string }[] = [
    { key: 'role', text: t('chat.quickPrompts.role', { jobTitle }) },
    { key: 'company', text: t('chat.quickPrompts.company', { companyName: companyName ?? t('chat.thisCompany') }) },
    { key: 'fit', text: t('chat.quickPrompts.fit') },
  ];

  async function sendMessage(text: string) {
    if (!text.trim() || loading) return;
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
      const res = await publicJobApi.jobFitChat(slug, { message: text, sessionToken });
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
  const isEmpty = messages.length === 0 && !loading;

  return (
    <Paper elevation={1} sx={{ p: 2.5, mb: 3 }} data-testid="job-fit-chat">
      <Stack direction="row" alignItems="center" sx={{ mb: 1 }}>
        <SmartToyIcon color="primary" sx={{ mr: 1, fontSize: 22 }} />
        <Typography variant="subtitle1" fontWeight={600}>
          {t('chat.title', { jobTitle })}
        </Typography>
      </Stack>

      {latestScore && (
        <Box sx={{ mb: 1.5 }}>
          <JobFitScoreBadge score={latestScore} />
        </Box>
      )}

      {!isEmpty && (
        <Box
          sx={{
            maxHeight: 320,
            overflowY: 'auto',
            bgcolor: 'background.default',
            border: '1px solid',
            borderColor: 'divider',
            borderRadius: 1,
            p: 1.5,
            mb: 1.5,
          }}
          data-testid="job-fit-chat-messages"
        >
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
              <Typography variant="caption" color="text.secondary">{t('chat.thinking')}</Typography>
            </Stack>
          )}
          <div ref={endRef} />
        </Box>
      )}

      {isEmpty && (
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

      {error && (
        <Typography variant="caption" color="error" sx={{ display: 'block', mb: 1 }}>
          {error}
        </Typography>
      )}

      {/* Spec 039 — implied-consent notice, visible before the first message. */}
      <ChatConsentNotice />
      <Stack direction="row" spacing={1}>
        <TextField
          fullWidth
          size="small"
          placeholder={t('chat.placeholder')}
          value={input}
          onChange={(e) => setInput(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === 'Enter' && !e.shiftKey) {
              e.preventDefault();
              handleSend();
            }
          }}
          disabled={loading}
          inputProps={{ 'data-testid': 'job-fit-chat-input' }}
        />
        <Button
          variant="contained"
          onClick={handleSend}
          disabled={loading || input.trim().length === 0}
          startIcon={<SendIcon />}
          data-testid="job-fit-chat-send"
        >
          {t('chat.send')}
        </Button>
      </Stack>
    </Paper>
  );
}
