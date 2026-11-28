import axios from 'axios';
import { attachUiLocale, uiLocaleHeader } from './uiLocale';
import apiClient from './client';
import type { ChatResponse, ChatAnalyticsResponse, StageEvent } from '../types/chat';

// Separate axios instance for public chat endpoints (no auth token)
const publicChatClient = axios.create({
  baseURL: `${import.meta.env.BASE_URL}api`,
  headers: {
    'Content-Type': 'application/json',
  },
});
attachUiLocale(publicChatClient);

/**
 * Spec 055 Phase 0 — test-mode fields are honoured only for the profile owner, proved by the
 * JWT. The header is attached ONLY on test-mode requests: on the visitor path a logged-in user
 * of another tenant would get their tenant filter applied to the profile lookup (404).
 */
export function operatorAuthHeader(): Record<string, string> {
  try {
    const token = localStorage.getItem('token');
    return token ? { Authorization: `Bearer ${token}` } : {};
  } catch {
    return {};
  }
}

/** Spec 055 — whether a test-mode console may be shown (server still checks ownership). */
export function hasOperatorSession(): boolean {
  return Object.keys(operatorAuthHeader()).length > 0;
}

/** Spec 044 — payload for the streaming (test-mode) chat turn. */
export interface ChatStreamParams {
  message: string;
  sessionToken: string | null;
  visitorToken?: string | null;
  ragStrategy?: string | null;
  debug?: boolean;
  freshContext?: boolean;
  /** Spec 045 — test-mode only: guardrail keys to omit from the system prompt. */
  disabledGuardrails?: string[];
  /** Spec 046 — test-mode only: force HyDE on. */
  enableHyde?: boolean;
  /** Spec 047 — test-mode: rerank on default answer model / skip compression. */
  rerankFull?: boolean;
  disableCompression?: boolean;
  /** Spec 057 — test-mode: Jev input guard (observe) / enforce (block). */
  jevGuard?: boolean;
  jevEnforce?: boolean;
}

/** Spec 044 — callbacks for the live SSE stream. */
export interface ChatStreamHandlers {
  onStage: (e: StageEvent) => void;
  onMessage: (r: ChatResponse) => void;
  onError: (code: string, message: string) => void;
}

/** Parse one SSE frame (`event:`/`data:` lines) and dispatch to the right handler. */
function dispatchSseFrame(frame: string, handlers: ChatStreamHandlers): void {
  let event = 'message';
  const dataLines: string[] = [];
  for (const line of frame.split('\n')) {
    if (line.startsWith(':')) continue; // SSE comment / heartbeat
    if (line.startsWith('event:')) event = line.slice(6).trim();
    else if (line.startsWith('data:')) dataLines.push(line.slice(5).replace(/^ /, ''));
  }
  if (dataLines.length === 0) return;
  let payload: any;
  try {
    payload = JSON.parse(dataLines.join('\n'));
  } catch {
    return;
  }
  if (event === 'stage') handlers.onStage(payload as StageEvent);
  else if (event === 'message') handlers.onMessage(payload as ChatResponse);
  else if (event === 'error') handlers.onError(payload?.code ?? 'error', payload?.message ?? 'error');
}

export const chatApi = {
  sendMessage: async (
    slug: string,
    message: string,
    sessionToken: string | null,
    visitorToken?: string | null,
    ragStrategy?: string | null,
    debug?: boolean,
    freshContext?: boolean,
    disabledGuardrails?: string[],
    enableHyde?: boolean,
    rerankFull?: boolean,
    disableCompression?: boolean,
    jevGuard?: boolean,
    jevEnforce?: boolean
  ): Promise<ChatResponse> => {
    const testMode = !!(ragStrategy || debug || freshContext || enableHyde || rerankFull
      || disableCompression || (disabledGuardrails && disabledGuardrails.length)
      || jevGuard || jevEnforce);
    const response = await publicChatClient.post<ChatResponse>(
      `/public/chat/${slug}/messages`,
      // Spec 042 — ragStrategy only present in test mode; undefined is dropped by axios.
      // Spec 043 — debug requests the full trace; freshContext skips history.
      // Spec 045 — disabledGuardrails only honored in test mode (backend-gated).
      {
        message,
        sessionToken,
        visitorToken,
        ragStrategy: ragStrategy ?? undefined,
        debug: debug ? true : undefined,
        freshContext: freshContext ? true : undefined,
        disabledGuardrails: disabledGuardrails && disabledGuardrails.length ? disabledGuardrails : undefined,
        enableHyde: enableHyde ? true : undefined,
        rerankFull: rerankFull ? true : undefined,
        disableCompression: disableCompression ? true : undefined,
        jevGuard: jevGuard ? true : undefined,
        jevEnforce: jevEnforce ? true : undefined,
      },
      testMode ? { headers: operatorAuthHeader() } : undefined
    );
    return response.data;
  },

  /**
   * Spec 044 — streaming (test-mode) chat turn. Opens a POST → text/event-stream
   * and drives the handlers as `stage` events arrive live, then a terminal
   * `message` (or `error`). Uses fetch + ReadableStream because EventSource is
   * GET-only. Subpath-safe via import.meta.env.BASE_URL.
   */
  sendMessageStream: async (
    slug: string,
    params: ChatStreamParams,
    handlers: ChatStreamHandlers
  ): Promise<void> => {
    const res = await fetch(`${import.meta.env.BASE_URL}api/public/chat/${slug}/messages/stream`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        Accept: 'text/event-stream',
        ...uiLocaleHeader(),
        ...operatorAuthHeader(),
      },
      body: JSON.stringify({
        message: params.message,
        sessionToken: params.sessionToken,
        visitorToken: params.visitorToken,
        ragStrategy: params.ragStrategy ?? undefined,
        debug: params.debug ? true : undefined,
        freshContext: params.freshContext ? true : undefined,
        disabledGuardrails:
          params.disabledGuardrails && params.disabledGuardrails.length
            ? params.disabledGuardrails
            : undefined,
        enableHyde: params.enableHyde ? true : undefined,
        rerankFull: params.rerankFull ? true : undefined,
        disableCompression: params.disableCompression ? true : undefined,
        jevGuard: params.jevGuard ? true : undefined,
        jevEnforce: params.jevEnforce ? true : undefined,
      }),
    });

    if (!res.ok || !res.body) {
      handlers.onError(`http_${res.status}`, 'stream failed to start');
      return;
    }

    const reader = res.body.getReader();
    const decoder = new TextDecoder();
    let buf = '';
    for (;;) {
      const { value, done } = await reader.read();
      if (done) break;
      buf += decoder.decode(value, { stream: true });
      let idx: number;
      while ((idx = buf.indexOf('\n\n')) >= 0) {
        const frame = buf.slice(0, idx);
        buf = buf.slice(idx + 2);
        if (frame.trim()) dispatchSseFrame(frame, handlers);
      }
    }
    // Flush a trailing frame with no final blank line.
    if (buf.trim()) dispatchSseFrame(buf, handlers);
  },

  getAnalytics: async (): Promise<ChatAnalyticsResponse> => {
    const response = await apiClient.get<ChatAnalyticsResponse>('/chat/analytics');
    return response.data;
  },

  /**
   * Spec 048 — visitor leaves contact when chat can't process the message
   * (credits exhausted / provider down). Requires the same consented
   * visitorToken as messaging.
   */
  leaveContact: async (
    slug: string,
    payload: { visitorToken: string; name: string; email: string; company?: string; message?: string }
  ): Promise<void> => {
    await publicChatClient.post(`/public/chat/${slug}/contact-request`, payload);
  },
};
