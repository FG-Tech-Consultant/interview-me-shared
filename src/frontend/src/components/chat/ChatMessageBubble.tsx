import React from 'react';
import { useTranslation } from 'react-i18next';
import { Box, Paper, Typography } from '@mui/material';
import { ChatTraceConsole } from './ChatTraceConsole';
import { ChatStageTimeline } from './ChatStageTimeline';
import type { ChatMessageDisplay } from '../../types/chat';

interface ChatMessageBubbleProps {
  message: ChatMessageDisplay;
}

function useFormatTimestamp() {
  const { t } = useTranslation('chat');

  return (date: Date): string => {
    const now = new Date();
    const diffMs = now.getTime() - date.getTime();
    const diffMin = Math.floor(diffMs / 60000);

    if (diffMin < 1) return t('time.justNow');
    if (diffMin < 60) return t('time.minAgo', { count: diffMin });
    const diffHours = Math.floor(diffMin / 60);
    if (diffHours < 24) return t('time.hoursAgo', { count: diffHours });
    return date.toLocaleDateString();
  };
}

export const ChatMessageBubble: React.FC<ChatMessageBubbleProps> = ({ message }) => {
  const isUser = message.role === 'user';
  const isFailed = message.status === 'failed';
  const isAssistant = !isUser && !isFailed;
  const formatTimestamp = useFormatTimestamp();

  return (
    <>
    <Box
      sx={{
        display: 'flex',
        justifyContent: isUser ? 'flex-end' : 'flex-start',
        mb: 1.5,
        px: 1,
      }}
    >
      <Paper
        elevation={0}
        sx={{
          p: 1.5,
          maxWidth: '80%',
          borderRadius: 2,
          // Theme-aware: assistant bubble uses `background.paper` so it contrasts
          // with the message-area `background.default` in BOTH light and dark
          // (grey.100 was near-white in dark → unreadable).
          border: isAssistant ? '1px solid' : 'none',
          borderColor: 'divider',
          bgcolor: isFailed
            ? 'error.light'
            : isUser
              ? 'primary.main'
              : 'background.paper',
          color: isFailed
            ? 'error.contrastText'
            : isUser
              ? 'primary.contrastText'
              : 'text.primary',
        }}
      >
        <Typography
          variant="body2"
          sx={{ whiteSpace: 'pre-wrap', wordBreak: 'break-word' }}
        >
          {message.content}
        </Typography>
        <Typography
          variant="caption"
          sx={{
            display: 'block',
            mt: 0.5,
            textAlign: isUser ? 'right' : 'left',
            opacity: 0.7,
          }}
        >
          {formatTimestamp(message.timestamp)}
        </Typography>
        {/* Spec 042 — retrieval telemetry shown only when a strategy was requested */}
        {message.ragDebug && (
          <Typography
            variant="caption"
            data-testid="rag-debug-info"
            sx={{
              display: 'block',
              mt: 0.25,
              opacity: 0.6,
              fontFamily: 'monospace',
              fontSize: '0.65rem',
            }}
          >
            {message.ragDebug.strategy} · {message.ragDebug.retrievalMs}ms · {message.ragDebug.contextChars} chars
          </Typography>
        )}
      </Paper>
    </Box>
    {/* Spec 044 — live pipeline stage timeline (test mode; fills in row-by-row while streaming). */}
    {message.stages !== undefined && (
      <Box sx={{ px: 1, mb: 1 }}>
        <ChatStageTimeline stages={message.stages} running={message.status === 'sending'} />
      </Box>
    )}
    {/* Spec 043 — full pipeline trace console (test mode only; wide, full-width). */}
    {message.ragTrace && (
      <Box sx={{ px: 1, mb: 1.5 }}>
        <ChatTraceConsole trace={message.ragTrace} />
      </Box>
    )}
    </>
  );
};
