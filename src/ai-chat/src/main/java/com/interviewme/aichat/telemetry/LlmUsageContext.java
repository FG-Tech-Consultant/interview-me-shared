package com.interviewme.aichat.telemetry;

/**
 * Spec 049 — turn-scoped thread-local carrying the conversation coordinates of the
 * LLM call currently in flight, so {@code LlmUsageTrackingService} can stamp
 * {@code chat_session_id} / {@code session_kind} / {@code turn_index} onto every
 * {@code llm_usage_event} row without threading two more parameters through the six
 * public overloads of {@code LlmRouterService} and its ~15 call sites.
 *
 * <p>Mirrors the established {@code FakeLlmHolder} (Spec 037) pattern: a thread-local
 * read inside {@code LlmRouterService.invoke()}. Thread affinity holds because all
 * three chat services call the router synchronously inside the method that opened the
 * scope — including the SSE streaming path, whose {@code processMessageStreaming}
 * delegates to the same {@code doProcess} body.
 *
 * <p>Scope covers the WHOLE turn, not just the answer call. That is deliberate: RAG
 * side-calls (HyDE query rewrite, LLM rerank) are part of what a question costs, so
 * they must be attributed to the same session and turn for "cost per question" to be
 * truthful.
 *
 * <p>Usage is try-with-resources only:
 * <pre>{@code
 * try (var ignored = LlmUsageContext.open(sessionId, sessionKind, turnIndex)) {
 *     ... router call ...
 * }
 * }</pre>
 * {@link Handle#close()} restores the <em>previous</em> scope rather than blind-clearing,
 * so nesting (a service that internally calls another scoped service) cannot silently
 * drop the outer attribution.
 */
public final class LlmUsageContext {

    private static final ThreadLocal<Scope> HOLDER = new ThreadLocal<>();

    private LlmUsageContext() {
        throw new AssertionError("no instances");
    }

    /**
     * Opens a turn scope for the current thread. Never returns null — the handle is
     * safe to close even when all arguments were null (it simply restores).
     */
    public static Handle open(Long chatSessionId, String sessionKind, Integer turnIndex) {
        Scope previous = HOLDER.get();
        HOLDER.set(new Scope(chatSessionId, sessionKind, turnIndex, null));
        return new Handle(previous);
    }

    /**
     * Spec 050 — stamps the prompt-template hash onto the open scope.
     *
     * <p>Separate from {@link #open} because the scope is opened at the top of the turn
     * but the system prompt is only assembled several steps later, after retrieval. A
     * no-op when no scope is open, so non-conversational callers need no guard.
     *
     * @see PromptHash
     */
    public static void stampPromptHash(String promptHash) {
        Scope scope = HOLDER.get();
        if (scope == null) {
            return;
        }
        HOLDER.set(new Scope(scope.chatSessionId(), scope.sessionKind(), scope.turnIndex(), promptHash));
    }

    /** Current turn scope, or {@code null} when the call is not part of a conversation. */
    public static Scope current() {
        return HOLDER.get();
    }

    /** Hard reset. Prefer {@link Handle#close()}; this exists for filters and tests. */
    public static void clear() {
        HOLDER.remove();
    }

    /**
     * Immutable conversation coordinates of the in-flight call. {@code promptHash} is
     * null until {@link #stampPromptHash} runs, and stays null for calls that have no
     * versioned template (RAG side-calls such as HyDE rewrite and rerank).
     */
    public record Scope(Long chatSessionId, String sessionKind, Integer turnIndex, String promptHash) {
    }

    /** Restores the enclosing scope on {@link #close()}. */
    public static final class Handle implements AutoCloseable {

        private final Scope previous;

        private Handle(Scope previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            if (previous == null) {
                HOLDER.remove();
            } else {
                HOLDER.set(previous);
            }
        }
    }
}
