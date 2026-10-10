package com.interviewme.aichat.lc4j.routing;

import com.interviewme.aichat.client.LlmResponse;
import com.interviewme.aichat.client.LlmSource;
import dev.langchain4j.model.chat.request.ChatRequest;

/**
 * Spec 053 L-007 — per-call attribution carried on the calling thread while one LLM call runs.
 *
 * <p>LangChain4j's {@code ChatModel} API has no slot for "which tenant / user / request kind is
 * this", and AiServices builds the {@code ChatRequest} itself, so the facade (or a caller of
 * {@code LlmRouterService.chatModel(..)}) opens a scope; {@link RoutingChatModel} reads the
 * provider override from it and records which provider/model actually served the attempt;
 * {@link UsageTrackingChatModelListener} copies it into the listener attributes and writes the
 * usage row from it. Listener callbacks of synchronous {@code chat(..)} run on the same thread.
 *
 * <p>Scopes nest: {@link Scope#close()} restores the enclosing context.
 */
public final class LlmCallContext {

    public static final String DEFAULT_REQUEST_KIND = "UNSPECIFIED";

    private static final ThreadLocal<LlmCallContext> HOLDER = new ThreadLocal<>();

    private final Long tenantId;
    private final Long userId;
    private final String requestKind;
    private final LlmSource source;
    private final String providerOverride;

    // ── written during the call (thread-confined) ──
    private String servedProvider;
    private String servedModel;
    private boolean openAiCompatible;
    private long attemptStartMillis;
    private ChatRequest sentRequest;
    private LlmResponse response;

    private LlmCallContext(Long tenantId, Long userId, String requestKind, LlmSource source, String providerOverride) {
        this.tenantId = tenantId;
        this.userId = userId;
        this.requestKind = requestKind != null ? requestKind : DEFAULT_REQUEST_KIND;
        this.source = source != null ? source : LlmSource.PLATFORM_PROXY;
        this.providerOverride = providerOverride;
    }

    /** Opens a scope for one call. {@code providerOverride == null} = routed path (LB + failover). */
    public static Scope open(Long tenantId, Long userId, String requestKind, LlmSource source, String providerOverride) {
        LlmCallContext previous = HOLDER.get();
        LlmCallContext ctx = new LlmCallContext(tenantId, userId, requestKind, source, providerOverride);
        HOLDER.set(ctx);
        return new Scope(ctx, previous);
    }

    /** Same attribution as {@code base} (if any), with another provider override. */
    public static Scope openLike(LlmCallContext base, String providerOverride) {
        if (base == null) {
            return open(null, null, null, LlmSource.PLATFORM_PROXY, providerOverride);
        }
        return open(base.tenantId, base.userId, base.requestKind, base.source, providerOverride);
    }

    /** The innermost open context, or {@code null}. */
    public static LlmCallContext current() {
        return HOLDER.get();
    }

    public Long tenantId() {
        return tenantId;
    }

    public Long userId() {
        return userId;
    }

    public String requestKind() {
        return requestKind;
    }

    public LlmSource source() {
        return source;
    }

    public String providerOverride() {
        return providerOverride;
    }

    public String servedProvider() {
        return servedProvider;
    }

    public String servedModel() {
        return servedModel;
    }

    public boolean openAiCompatible() {
        return openAiCompatible;
    }

    public long attemptStartMillis() {
        return attemptStartMillis;
    }

    /** The exact request handed to the provider (or the fake) on the last attempt. */
    public ChatRequest sentRequest() {
        return sentRequest;
    }

    /** The tracked response of the successful attempt (set by the usage listener). */
    public LlmResponse response() {
        return response;
    }

    void beginAttempt(String provider, String model, boolean openAiCompatible, ChatRequest request) {
        this.servedProvider = provider;
        this.servedModel = model;
        this.openAiCompatible = openAiCompatible;
        this.attemptStartMillis = System.currentTimeMillis();
        this.sentRequest = request;
        this.response = null;
    }

    void recordResponse(LlmResponse response) {
        this.response = response;
    }

    /**
     * Copies what {@code inner} (a nested scope that ran the call) recorded about the served
     * attempt into this context, so a caller holding the outer scope can read the tracked
     * response (provider, model, normalised usage) after the nested scope closed.
     */
    public void adoptServed(LlmCallContext inner) {
        if (inner == null || inner == this) return;
        this.servedProvider = inner.servedProvider;
        this.servedModel = inner.servedModel;
        this.openAiCompatible = inner.openAiCompatible;
        this.attemptStartMillis = inner.attemptStartMillis;
        this.sentRequest = inner.sentRequest;
        this.response = inner.response;
    }

    /** Closes the scope, restoring the enclosing context. */
    public static final class Scope implements AutoCloseable {
        private final LlmCallContext context;
        private final LlmCallContext previous;

        private Scope(LlmCallContext context, LlmCallContext previous) {
            this.context = context;
            this.previous = previous;
        }

        public LlmCallContext context() {
            return context;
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
