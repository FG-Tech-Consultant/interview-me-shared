import { useState, useCallback, useRef } from 'react';
import { useTranslation } from 'react-i18next';
import { chatApi } from '../api/chatApi';
import type { ChatMessageDisplay, QuotaInfo } from '../types/chat';

interface UseChatReturn {
  messages: ChatMessageDisplay[];
  sendMessage: (text: string) => Promise<void>;
  isLoading: boolean;
  error: string | null;
  quotaInfo: QuotaInfo | null;
  isOpen: boolean;
  toggle: () => void;
  clearError: () => void;
  sessionToken: string | null;
  /** Spec 048 — true after a credits-exhausted rejection; drives the leave-contact prompt. */
  quotaExhausted: boolean;
}

export function useChat(
  slug: string,
  profileName: string,
  visitorToken?: string | null,
  ragStrategy?: string | null,
  debug?: boolean,
  freshContext?: boolean,
  /** Spec 044 — when true (test mode), send via the live SSE streaming endpoint. */
  stream?: boolean,
  /** Spec 045 — test-mode guardrail keys to disable in the system prompt. */
  disabledGuardrails?: string[],
  /** Spec 046 — test-mode: force HyDE on (off by default). */
  enableHyde?: boolean,
  /** Spec 047 — test-mode: rerank on default answer model / skip compression. */
  rerankFull?: boolean,
  disableCompression?: boolean,
  /** Spec 057 — test-mode: Jev input guard (observe) / enforce (block on malicious). */
  jevGuard?: boolean,
  jevEnforce?: boolean
): UseChatReturn {
  const { t } = useTranslation('chat');
  const [messages, setMessages] = useState<ChatMessageDisplay[]>([]);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [quotaInfo, setQuotaInfo] = useState<QuotaInfo | null>(null);
  const [quotaExhausted, setQuotaExhausted] = useState(false);
  const [isOpen, setIsOpen] = useState(false);
  const [sessionToken, setSessionToken] = useState<string | null>(() => {
    try {
      return localStorage.getItem(`chat_session_${slug}`);
    } catch {
      return null;
    }
  });
  const hasGreeted = useRef(false);

  const firstName = profileName.split(' ')[0];

  // Spec 048 — SSE error codes and HTTP statuses map to the same i18n taxonomy.
  // The quota case flips quotaExhausted so the UI can offer leave-contact.
  const resolveErrorMessage = useCallback(
    (code: string | null, status: number | null, fallback?: string): string => {
      if (code === 'quota_exhausted' || status === 402) {
        setQuotaExhausted(true);
        return t('errors.quotaExhaustedVisitor', { name: firstName });
      }
      if (code === 'rate_limited' || status === 429) return t('errors.rateLimit');
      if (code === 'llm_unavailable' || status === 503) return t('errors.unavailable');
      if (status === 404) return t('errors.notFound');
      return fallback || t('errors.generic');
    },
    [t, firstName]
  );

  const addGreeting = useCallback(() => {
    if (!hasGreeted.current) {
      hasGreeted.current = true;
      setMessages([
        {
          id: 'greeting',
          role: 'assistant',
          content: t('greeting', { name: firstName }),
          timestamp: new Date(),
          status: 'delivered',
        },
      ]);
    }
  }, [firstName, t]);

  const toggle = useCallback(() => {
    setIsOpen((prev) => {
      if (!prev) {
        addGreeting();
      }
      return !prev;
    });
  }, [addGreeting]);

  const clearError = useCallback(() => setError(null), []);

  const sendMessage = useCallback(
    async (text: string) => {
      if (!text.trim() || isLoading) return;

      setError(null);

      // Optimistic add user message
      const userMsg: ChatMessageDisplay = {
        id: `user-${Date.now()}`,
        role: 'user',
        content: text.trim(),
        timestamp: new Date(),
        status: 'delivered',
      };
      setMessages((prev) => [...prev, userMsg]);
      setIsLoading(true);

      // Spec 044 — test-mode streaming path: append an assistant placeholder and
      // fill in stage-timing rows live over SSE, then finalize on the terminal event.
      if (stream) {
        const pendingId = `assistant-pending-${Date.now()}`;
        setMessages((prev) => [
          ...prev,
          {
            id: pendingId,
            role: 'assistant',
            content: '',
            timestamp: new Date(),
            status: 'sending',
            stages: [],
          },
        ]);
        try {
          await chatApi.sendMessageStream(
            slug,
            { message: text.trim(), sessionToken, visitorToken, ragStrategy, debug, freshContext, disabledGuardrails, enableHyde, rerankFull, disableCompression, jevGuard, jevEnforce },
            {
              onStage: (e) =>
                setMessages((prev) =>
                  prev.map((m) =>
                    m.id === pendingId ? { ...m, stages: [...(m.stages ?? []), e] } : m
                  )
                ),
              onMessage: (r) => {
                if (r.sessionToken) {
                  setSessionToken(r.sessionToken);
                  try {
                    localStorage.setItem(`chat_session_${slug}`, r.sessionToken);
                  } catch {
                    // localStorage not available
                  }
                }
                setMessages((prev) =>
                  prev.map((m) =>
                    m.id === pendingId
                      ? {
                          ...m,
                          id: `assistant-${r.messageId}`,
                          content: r.message,
                          status: 'delivered',
                          ragDebug: r.ragDebug ?? undefined,
                          ragTrace: r.ragTrace ?? undefined,
                        }
                      : m
                  )
                );
                if (r.quotaInfo) setQuotaInfo(r.quotaInfo);
              },
              onError: (code, _message) => {
                // Spec 048 — never surface the raw server message; translate the code.
                const msg = resolveErrorMessage(code, null);
                setError(msg);
                setMessages((prev) =>
                  prev.map((m) =>
                    m.id === pendingId ? { ...m, content: msg, status: 'failed' } : m
                  )
                );
              },
            }
          );
        } catch {
          const msg = t('errors.generic');
          setError(msg);
          setMessages((prev) =>
            prev.map((m) => (m.id === pendingId ? { ...m, content: msg, status: 'failed' } : m))
          );
        } finally {
          setIsLoading(false);
        }
        return;
      }

      try {
        const response = await chatApi.sendMessage(slug, text.trim(), sessionToken, visitorToken, ragStrategy, debug, freshContext, disabledGuardrails, enableHyde, rerankFull, disableCompression, jevGuard, jevEnforce);

        // Save session token
        if (response.sessionToken) {
          setSessionToken(response.sessionToken);
          try {
            localStorage.setItem(`chat_session_${slug}`, response.sessionToken);
          } catch {
            // localStorage not available
          }
        }

        // Add assistant message (spec 042 — carry retrieval telemetry in test mode)
        const assistantMsg: ChatMessageDisplay = {
          id: `assistant-${response.messageId}`,
          role: 'assistant',
          content: response.message,
          timestamp: new Date(),
          status: 'delivered',
          ragDebug: response.ragDebug ?? undefined,
          ragTrace: response.ragTrace ?? undefined,
        };
        setMessages((prev) => [...prev, assistantMsg]);
        setQuotaInfo(response.quotaInfo);
      } catch (err: any) {
        const status = err?.response?.status ?? null;
        const data = err?.response?.data;

        const errorMessage = resolveErrorMessage(null, status, data?.message);

        setError(errorMessage);

        // Add error message
        const errorMsg: ChatMessageDisplay = {
          id: `error-${Date.now()}`,
          role: 'assistant',
          content: errorMessage,
          timestamp: new Date(),
          status: 'failed',
        };
        setMessages((prev) => [...prev, errorMsg]);
      } finally {
        setIsLoading(false);
      }
    },
    [slug, sessionToken, isLoading, t, visitorToken, ragStrategy, debug, freshContext, stream, disabledGuardrails, enableHyde, rerankFull, disableCompression, jevGuard, jevEnforce, resolveErrorMessage]
  );

  return {
    messages,
    sendMessage,
    isLoading,
    error,
    quotaInfo,
    isOpen,
    toggle,
    clearError,
    sessionToken,
    quotaExhausted,
  };
}
