import React, { useRef, useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import {
  Box,
  Paper,
  Typography,
  IconButton,
  Divider,
  MenuItem,
  Select,
  Checkbox,
  FormControlLabel,
  Tooltip,
  useMediaQuery,
  useTheme,
} from '@mui/material';
import CloseIcon from '@mui/icons-material/Close';
import { ChatMessageBubble } from './ChatMessageBubble';
import { ChatTypingIndicator } from './ChatTypingIndicator';
import { ChatInput } from './ChatInput';
import { ChatQuotaWarning } from './ChatQuotaWarning';
import { ChatConsentGate } from './ChatConsentGate';
import { ChatLeaveContactForm } from './ChatLeaveContactForm';
import { acceptChatConsent } from '../../api/legalApi';
import { SELECTABLE_STRATEGIES, GUARDRAIL_KEYS } from '../../types/chat';
import type { ChatMessageDisplay, QuotaInfo, SelectableStrategy } from '../../types/chat';

interface ChatPanelProps {
  profileName: string;
  /** Wave 27 — Profile.agentName when set; falls back to "{firstName}'s AI". */
  agentName?: string | null;
  messages: ChatMessageDisplay[];
  isLoading: boolean;
  quotaInfo: QuotaInfo | null;
  onSend: (text: string) => void;
  onClose: () => void;
  /** Spec 040 — consent gate wiring. */
  slug: string;
  visitorToken: string | null;
  consented: boolean;
  onConsent: () => void;
  /** Spec 042 — test-mode RAG strategy selector for live demos. */
  testMode?: boolean;
  ragStrategy?: SelectableStrategy;
  onRagStrategyChange?: (strategy: SelectableStrategy) => void;
  /** Spec 043 — "clean session" toggle (no prior history). */
  freshContext?: boolean;
  onFreshContextChange?: (value: boolean) => void;
  /** Spec 045 — guardrail keys currently disabled (test mode). */
  disabledGuardrails?: string[];
  onDisabledGuardrailsChange?: (keys: string[]) => void;
  /** Spec 046 — force HyDE on (off by default). */
  enableHyde?: boolean;
  onEnableHydeChange?: (value: boolean) => void;
  /** Spec 047 — rerank on default answer model; skip compression. */
  rerankFull?: boolean;
  onRerankFullChange?: (value: boolean) => void;
  disableCompression?: boolean;
  onDisableCompressionChange?: (value: boolean) => void;
  /** Spec 057 — Jev input guard (observe) and enforce (block on malicious). */
  jevGuard?: boolean;
  onJevGuardChange?: (value: boolean) => void;
  jevEnforce?: boolean;
  onJevEnforceChange?: (value: boolean) => void;
  /** Spec 048 — server rejected a message with credits exhausted: offer leave-contact. */
  creditsExhausted?: boolean;
}

export const ChatPanel: React.FC<ChatPanelProps> = ({
  profileName,
  agentName,
  messages,
  isLoading,
  quotaInfo,
  onSend,
  onClose,
  slug,
  visitorToken,
  consented,
  onConsent,
  testMode = false,
  ragStrategy = 'ADVANCED_FULL',
  onRagStrategyChange,
  freshContext = true,
  onFreshContextChange,
  disabledGuardrails = [],
  onDisabledGuardrailsChange,
  enableHyde = false,
  onEnableHydeChange,
  rerankFull = false,
  onRerankFullChange,
  disableCompression = false,
  onDisableCompressionChange,
  jevGuard = false,
  onJevGuardChange,
  jevEnforce = false,
  onJevEnforceChange,
  creditsExhausted = false,
}) => {
  const toggleGuardrail = (key: string, enabled: boolean) => {
    // Checked = guardrail ON. Unchecking adds the key to the disabled list.
    const next = enabled
      ? disabledGuardrails.filter((k) => k !== key)
      : Array.from(new Set([...disabledGuardrails, key]));
    onDisabledGuardrailsChange?.(next);
  };
  const messagesEndRef = useRef<HTMLDivElement>(null);
  const theme = useTheme();
  const isMobile = useMediaQuery(theme.breakpoints.down('sm'));
  const { t } = useTranslation('chat');

  useEffect(() => {
    messagesEndRef.current?.scrollIntoView({ behavior: 'smooth' });
  }, [messages, isLoading]);

  const quotaExhausted = quotaInfo?.usingCoins === true && quotaInfo?.freeRemaining === 0;
  // Spec 040 — input stays locked until the visitor accepts the consent gate.
  const isDisabled = isLoading || quotaExhausted || !consented;

  const inputPlaceholder = !consented
    ? t('consent.lockedPlaceholder')
    : quotaExhausted
      ? t('unavailable')
      : t('placeholder');

  return (
    <Paper
      elevation={8}
      sx={{
        position: 'fixed',
        bottom: isMobile ? 0 : 24,
        right: isMobile ? 0 : 24,
        ...(isMobile && { top: 0, left: 0 }),
        // Spec 043 — test mode ~doubles the panel to fit the trace console.
        width: isMobile ? '100%' : testMode ? 'min(96vw, 820px)' : 400,
        height: isMobile ? '100%' : testMode ? 'min(92vh, 720px)' : 520,
        display: 'flex',
        flexDirection: 'column',
        borderRadius: isMobile ? 0 : 3,
        overflow: 'hidden',
        zIndex: 1300,
        bgcolor: 'background.paper',
      }}
    >
      {/* Header */}
      <Box
        sx={{
          display: 'flex',
          alignItems: 'center',
          justifyContent: 'space-between',
          px: 2,
          py: 1.5,
          bgcolor: 'primary.main',
          color: 'primary.contrastText',
        }}
      >
        <Typography
          variant="subtitle1"
          fontWeight={600}
          noWrap
          data-testid={agentName ? 'chat-panel-named-header' : 'chat-panel-default-header'}
        >
          {agentName
            ? t('talkTo', { agentName, defaultValue: `Talk to ${agentName}` })
            : t('careerAssistant', { name: profileName.split(' ')[0] })}
        </Typography>
        <IconButton size="small" onClick={onClose} sx={{ color: 'inherit' }}>
          <CloseIcon fontSize="small" />
        </IconButton>
      </Box>

      <Divider />

      {/* Spec 042 — test-mode RAG strategy selector (only with ?test_mode=true) */}
      {testMode && (
        <Box
          sx={{
            display: 'flex',
            alignItems: 'center',
            gap: 1,
            px: 2,
            py: 0.75,
            bgcolor: 'action.hover',
          }}
        >
          <Typography variant="caption" color="text.secondary" noWrap>
            {t('testMode.label')}
          </Typography>
          <Select
            size="small"
            variant="standard"
            disableUnderline
            value={ragStrategy}
            onChange={(e) => onRagStrategyChange?.(e.target.value as SelectableStrategy)}
            data-testid="rag-strategy-select"
            sx={{ flex: 1, fontSize: '0.8rem' }}
          >
            {SELECTABLE_STRATEGIES.map((strategy) => (
              <MenuItem key={strategy} value={strategy} sx={{ fontSize: '0.8rem' }}>
                {t(`testMode.strategies.${strategy}`)}
              </MenuItem>
            ))}
          </Select>
          <Tooltip title={t('testMode.freshContextHint', { defaultValue: 'Answer with no prior conversation history — compare strategies on the same question cleanly.' })}>
            <FormControlLabel
              sx={{ m: 0, '& .MuiFormControlLabel-label': { fontSize: '0.72rem' } }}
              control={
                <Checkbox
                  size="small"
                  checked={freshContext}
                  onChange={(e) => onFreshContextChange?.(e.target.checked)}
                  data-testid="rag-fresh-context"
                  sx={{ p: 0.25 }}
                />
              }
              label={t('testMode.freshContext', { defaultValue: 'Clean session' })}
            />
          </Tooltip>
          <Tooltip title={t('testMode.hydeHint', { defaultValue: 'HyDE is a full extra LLM generation (6–18s), off by default. Enable to compare retrieval quality.' })}>
            <FormControlLabel
              sx={{ m: 0, '& .MuiFormControlLabel-label': { fontSize: '0.72rem' } }}
              control={
                <Checkbox
                  size="small"
                  checked={enableHyde}
                  onChange={(e) => onEnableHydeChange?.(e.target.checked)}
                  data-testid="rag-enable-hyde"
                  sx={{ p: 0.25 }}
                />
              }
              label={t('testMode.hyde', { defaultValue: 'HyDE' })}
            />
          </Tooltip>
          <Tooltip title={t('testMode.rerankFullHint', { defaultValue: 'Rerank runs on a fast local model by default. Check to run it on the answer model (slower, compare quality).' })}>
            <FormControlLabel
              sx={{ m: 0, '& .MuiFormControlLabel-label': { fontSize: '0.72rem' } }}
              control={
                <Checkbox
                  size="small"
                  checked={rerankFull}
                  onChange={(e) => onRerankFullChange?.(e.target.checked)}
                  data-testid="rag-rerank-full"
                  sx={{ p: 0.25 }}
                />
              }
              label={t('testMode.rerankFull', { defaultValue: 'Rerank: answer model' })}
            />
          </Tooltip>
          <Tooltip title={t('testMode.compressionHint', { defaultValue: 'Contextual compression is an LLM step that can refuse/nuke context (e.g. on injected content). Uncheck to send raw context straight to the answer LLM.' })}>
            <FormControlLabel
              sx={{ m: 0, '& .MuiFormControlLabel-label': { fontSize: '0.72rem' } }}
              control={
                <Checkbox
                  size="small"
                  checked={!disableCompression}
                  onChange={(e) => onDisableCompressionChange?.(!e.target.checked)}
                  data-testid="rag-compression"
                  sx={{ p: 0.25 }}
                />
              }
              label={t('testMode.compression', { defaultValue: 'Compression' })}
            />
          </Tooltip>
          {/* Spec 057 — Jev input guard. Observe records the verdict in the trace; enforce
              replaces the answer by the scope refusal when Jev says block. Without
              INTERVIEWME_JEV_* configured the verdict is "unavailable" and nothing changes. */}
          <Tooltip title={t('testMode.jevGuardHint', { defaultValue: 'Jev checks the message before retrieval and the LLM reply before it is shown. Verdicts show in the trace; the answer is not changed.' })}>
            <FormControlLabel
              sx={{ m: 0, '& .MuiFormControlLabel-label': { fontSize: '0.72rem' } }}
              control={
                <Checkbox
                  size="small"
                  checked={jevGuard}
                  onChange={(e) => onJevGuardChange?.(e.target.checked)}
                  data-testid="rag-guard-jev"
                  sx={{ p: 0.25 }}
                />
              }
              label={t('testMode.jevGuard', { defaultValue: 'Jev guard (observe)' })}
            />
          </Tooltip>
          <Tooltip title={t('testMode.jevEnforceHint', { defaultValue: 'Block on input skips the LLM; block on output replaces the reply. Flag and unavailable never block.' })}>
            <FormControlLabel
              sx={{ m: 0, '& .MuiFormControlLabel-label': { fontSize: '0.72rem' } }}
              disabled={!jevGuard}
              control={
                <Checkbox
                  size="small"
                  checked={jevGuard && jevEnforce}
                  disabled={!jevGuard}
                  onChange={(e) => onJevEnforceChange?.(e.target.checked)}
                  data-testid="rag-guard-jev-enforce"
                  sx={{ p: 0.25 }}
                />
              }
              label={t('testMode.jevEnforce', { defaultValue: 'Jev enforce (block)' })}
            />
          </Tooltip>
        </Box>
      )}
      {/* Spec 045 — per-guardrail toggles (test mode): omit a guardrail block from
          the system prompt to demo/test how the assistant behaves without it. */}
      {testMode && (
        <Box sx={{ px: 2, py: 0.75, bgcolor: 'action.hover' }}>
          <Typography variant="caption" color="text.secondary" sx={{ display: 'block', mb: 0.25 }}>
            {t('testMode.guardrails.title', { defaultValue: 'Guardrails (uncheck to disable)' })}
          </Typography>
          <Box sx={{ display: 'flex', flexWrap: 'wrap', gap: 0.25 }}>
            {GUARDRAIL_KEYS.map((key) => (
              <Tooltip
                key={key}
                title={t(`testMode.guardrails.hints.${key}`, { defaultValue: '' })}
              >
                <FormControlLabel
                  sx={{ m: 0, mr: 0.5, '& .MuiFormControlLabel-label': { fontSize: '0.7rem' } }}
                  control={
                    <Checkbox
                      size="small"
                      checked={!disabledGuardrails.includes(key)}
                      onChange={(e) => toggleGuardrail(key, e.target.checked)}
                      data-testid={`rag-guardrail-${key}`}
                      sx={{ p: 0.25 }}
                    />
                  }
                  label={t(`testMode.guardrails.labels.${key}`, { defaultValue: key })}
                />
              </Tooltip>
            ))}
          </Box>
        </Box>
      )}
      {testMode && <Divider />}

      {/* Messages */}
      <Box
        sx={{
          flex: 1,
          overflowY: 'auto',
          py: 1,
          bgcolor: 'background.default',
        }}
      >
        {messages.map((msg) => (
          <ChatMessageBubble key={msg.id} message={msg} />
        ))}
        {isLoading && <ChatTypingIndicator />}
        {creditsExhausted && <ChatLeaveContactForm slug={slug} visitorToken={visitorToken} />}
        {!consented && visitorToken && (
          <ChatConsentGate
            onProceed={() => acceptChatConsent(slug, visitorToken)}
            onAccepted={onConsent}
          />
        )}
        <div ref={messagesEndRef} />
      </Box>

      {/* Quota Warning */}
      <ChatQuotaWarning quotaInfo={quotaInfo} />

      <Divider />

      {/* Input */}
      <ChatInput
        onSend={onSend}
        disabled={isDisabled}
        placeholder={inputPlaceholder}
      />
    </Paper>
  );
};
