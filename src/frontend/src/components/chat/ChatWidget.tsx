import React, { useEffect, useState, useCallback } from 'react';
import { useTranslation } from 'react-i18next';
import { normalizeLocale } from '../../constants/locales';
import { ChatPanel } from './ChatPanel';
import { VisitorIdentificationDialog, type VisitorFormData } from './VisitorIdentificationDialog';
import { useChat } from '../../hooks/useChat';
import { visitorApi } from '../../api/visitorApi';
import { acceptChatConsent } from '../../api/legalApi';
import type { SelectableStrategy } from '../../types/chat';

interface ChatWidgetProps {
  slug: string;
  profileName: string;
  /** Wave 27 — optional Profile.agentName override; falls back to firstName + 's AI. */
  agentName?: string | null;
  externalOpen?: boolean;
  onOpenChange?: (open: boolean) => void;
  /** Spec 042 — ?test_mode=true: show the RAG strategy selector for live demos. */
  testMode?: boolean;
}

const VISITOR_TOKEN_KEY = (slug: string) => `visitor_token_${slug}`;
/** Spec 040 — per-session flag: the visitor accepted the in-chat consent gate. */
const CHAT_CONSENT_KEY = (slug: string) => `chat_consent_${slug}`;

export const ChatWidget: React.FC<ChatWidgetProps> = ({
  slug,
  profileName,
  agentName,
  externalOpen,
  onOpenChange,
  testMode = false,
}) => {
  const { i18n } = useTranslation();
  // Spec 042/043 — strategy only leaves this component when test mode is active.
  // 'DEFAULT' inspects the production pipeline (no explicit strategy on the wire).
  const [ragStrategy, setRagStrategy] = useState<SelectableStrategy>('ADVANCED_FULL');
  const effectiveStrategy = ragStrategy === 'DEFAULT' ? null : ragStrategy;
  // Spec 043 — "clean session": answer with no prior history so the same
  // question can be compared across strategies. Default on in test mode.
  const [freshContext, setFreshContext] = useState(true);
  // Spec 045 — guardrail keys disabled in test mode (for demos + behavioral testing).
  const [disabledGuardrails, setDisabledGuardrails] = useState<string[]>([]);
  // Spec 046 — HyDE is off by default; test mode can force it on to compare.
  const [enableHyde, setEnableHyde] = useState(false);
  // Spec 047 — rerank on the default answer model (vs fast local), and compression on/off.
  const [rerankFull, setRerankFull] = useState(false);
  const [disableCompression, setDisableCompression] = useState(false);
  // Spec 057 — Jev input guard: observe (verdict in the trace) and enforce (block the answer).
  // Enforce only means something with the guard on, so turning the guard off clears it.
  const [jevGuard, setJevGuardState] = useState(false);
  const [jevEnforce, setJevEnforce] = useState(false);
  const setJevGuard = useCallback((value: boolean) => {
    setJevGuardState(value);
    if (!value) setJevEnforce(false);
  }, []);

  const [visitorToken, setVisitorToken] = useState<string | null>(() => {
    try {
      return sessionStorage.getItem(VISITOR_TOKEN_KEY(slug));
    } catch {
      return null;
    }
  });
  const [showIdentify, setShowIdentify] = useState(false);
  const [identifyLoading, setIdentifyLoading] = useState(false);
  const [identifyError, setIdentifyError] = useState<string | null>(null);
  const [consented, setConsented] = useState<boolean>(() => {
    try {
      return !!sessionStorage.getItem(CHAT_CONSENT_KEY(slug));
    } catch {
      return false;
    }
  });

  const handleConsent = useCallback(() => {
    setConsented(true);
    try {
      sessionStorage.setItem(CHAT_CONSENT_KEY(slug), '1');
    } catch {
      // sessionStorage unavailable — consent still recorded server-side
    }
  }, [slug]);

  const {
    messages,
    sendMessage,
    isLoading,
    quotaInfo,
    isOpen,
    toggle,
    quotaExhausted,
  } = useChat(slug, profileName, visitorToken, testMode ? effectiveStrategy : null, testMode, testMode && freshContext, testMode, testMode ? disabledGuardrails : undefined, testMode && enableHyde, testMode && rerankFull, testMode && disableCompression, testMode && jevGuard, testMode && jevGuard && jevEnforce);

  // When external open is requested, check if visitor is identified
  useEffect(() => {
    if (externalOpen && !isOpen) {
      if (visitorToken) {
        toggle();
      } else {
        setShowIdentify(true);
      }
    }
  }, [externalOpen]); // eslint-disable-line react-hooks/exhaustive-deps

  // Notify parent of open state changes
  useEffect(() => {
    onOpenChange?.(isOpen || showIdentify);
  }, [isOpen, showIdentify]); // eslint-disable-line react-hooks/exhaustive-deps

  const handleIdentify = useCallback(async (data: VisitorFormData) => {
    setIdentifyLoading(true);
    setIdentifyError(null);
    try {
      const response = await visitorApi.identify(slug, { ...data, locale: normalizeLocale(i18n.language) });
      setVisitorToken(response.visitorToken);
      try {
        sessionStorage.setItem(VISITOR_TOKEN_KEY(slug), response.visitorToken);
      } catch {
        // sessionStorage not available
      }
      // The identify form now carries explicit terms acceptance, so record the
      // ANON_CHAT consent here and pre-satisfy the in-chat gate — no redundant
      // second prompt. On failure the ChatConsentGate stays as the fallback.
      try {
        await acceptChatConsent(slug, response.visitorToken);
        handleConsent();
      } catch {
        // consent not recorded — the in-chat gate will collect it instead
      }
      setShowIdentify(false);
      // Open the chat after identification
      if (!isOpen) {
        toggle();
      }
    } catch (err: any) {
      setIdentifyError(err?.response?.data?.message || 'Failed to identify. Please try again.');
    } finally {
      setIdentifyLoading(false);
    }
  }, [slug, isOpen, toggle, i18n.language, handleConsent]);

  const handleCloseIdentify = useCallback(() => {
    setShowIdentify(false);
    onOpenChange?.(false);
  }, [onOpenChange]);

  const handleToggle = useCallback(() => {
    if (!visitorToken && !isOpen) {
      // Need to identify first
      setShowIdentify(true);
    } else {
      toggle();
    }
  }, [visitorToken, isOpen, toggle]);

  if (!isOpen && !showIdentify) return null;

  return (
    <>
      <VisitorIdentificationDialog
        open={showIdentify}
        profileName={profileName}
        onIdentify={handleIdentify}
        onClose={handleCloseIdentify}
        isLoading={identifyLoading}
        error={identifyError}
      />
      {isOpen && (
        <ChatPanel
          profileName={profileName}
          agentName={agentName}
          messages={messages}
          isLoading={isLoading}
          quotaInfo={quotaInfo}
          onSend={sendMessage}
          onClose={handleToggle}
          slug={slug}
          visitorToken={visitorToken}
          consented={consented}
          onConsent={handleConsent}
          testMode={testMode}
          ragStrategy={ragStrategy}
          onRagStrategyChange={setRagStrategy}
          freshContext={freshContext}
          onFreshContextChange={setFreshContext}
          disabledGuardrails={disabledGuardrails}
          onDisabledGuardrailsChange={setDisabledGuardrails}
          enableHyde={enableHyde}
          onEnableHydeChange={setEnableHyde}
          rerankFull={rerankFull}
          onRerankFullChange={setRerankFull}
          disableCompression={disableCompression}
          onDisableCompressionChange={setDisableCompression}
          jevGuard={jevGuard}
          onJevGuardChange={setJevGuard}
          jevEnforce={jevEnforce}
          onJevEnforceChange={setJevEnforce}
          creditsExhausted={quotaExhausted}
        />
      )}
    </>
  );
};
