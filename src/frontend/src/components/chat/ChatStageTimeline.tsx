import React from 'react';
import { useTranslation } from 'react-i18next';
import { Box, Paper, Typography } from '@mui/material';
import type { StageEvent } from '../../types/chat';

interface ChatStageTimelineProps {
  stages: StageEvent[];
  /** True while the turn is still streaming (assistant message status === 'sending'). */
  running: boolean;
}

function formatMs(ms: number): string {
  if (ms >= 1000) return `${(ms / 1000).toFixed(1)}s`;
  return `${ms}ms`;
}

/**
 * Spec 044 — live RAG pipeline timeline. In test mode each stage row is appended
 * the moment its SSE `stage` event arrives, so the operator watches the pipeline
 * fill in (lexical → vector → re-rank[provider] → …) instead of waiting for the
 * whole turn. Reuses the backend `label`, falling back to an i18n key by stage.
 */
export const ChatStageTimeline: React.FC<ChatStageTimelineProps> = ({ stages, running }) => {
  const { t } = useTranslation('chat');
  const total = stages.reduce((sum, s) => sum + s.ms, 0);

  return (
    <Paper
      variant="outlined"
      data-testid="rag-stage-timeline"
      sx={{ p: 1, mt: 0.5, bgcolor: 'action.hover', borderRadius: 1.5 }}
    >
      <Typography
        variant="caption"
        sx={{ display: 'block', mb: 0.5, fontWeight: 600, opacity: 0.75 }}
      >
        {t('timeline.title', { defaultValue: 'Live pipeline' })}
      </Typography>

      {stages.map((s) => (
        <Box
          key={`${s.ordinal}-${s.key}`}
          data-testid="rag-stage-row"
          sx={{
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'baseline',
            fontFamily: 'monospace',
            fontSize: '0.68rem',
            py: 0.15,
          }}
        >
          <Box component="span" sx={{ opacity: 0.85 }}>
            {t(`timeline.stages.${s.key}`, { defaultValue: s.label })}
            {s.provider ? (
              <Box component="span" sx={{ opacity: 0.6 }}>
                {' · '}
                {s.provider}
              </Box>
            ) : null}
          </Box>
          <Box component="span" sx={{ fontWeight: 600, ml: 1, whiteSpace: 'nowrap' }}>
            {formatMs(s.ms)}
          </Box>
        </Box>
      ))}

      {running && (
        <Typography
          variant="caption"
          sx={{
            display: 'block',
            mt: 0.25,
            fontFamily: 'monospace',
            fontSize: '0.68rem',
            opacity: 0.5,
            animation: 'pulse 1.2s ease-in-out infinite',
            '@keyframes pulse': { '0%,100%': { opacity: 0.3 }, '50%': { opacity: 0.7 } },
          }}
        >
          {t('timeline.running', { defaultValue: '…running' })}
        </Typography>
      )}

      {!running && stages.length > 0 && (
        <Box
          sx={{
            display: 'flex',
            justifyContent: 'space-between',
            mt: 0.5,
            pt: 0.5,
            borderTop: '1px solid',
            borderColor: 'divider',
            fontFamily: 'monospace',
            fontSize: '0.68rem',
            fontWeight: 700,
          }}
        >
          <Box component="span">{t('timeline.total', { defaultValue: 'stages total' })}</Box>
          <Box component="span">{formatMs(total)}</Box>
        </Box>
      )}
    </Paper>
  );
};
