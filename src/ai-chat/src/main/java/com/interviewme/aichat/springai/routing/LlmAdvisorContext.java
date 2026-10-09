package com.interviewme.aichat.springai.routing;

import com.interviewme.aichat.client.LlmSource;

import java.util.HashMap;
import java.util.Map;

/**
 * Spec 053 S-007 — keys of the {@code ChatClient} advisor context. The facade sets the
 * request keys with {@code .advisors(a -> a.params(LlmAdvisorContext.params(..)))}; the
 * advisors read them, so no thread-local is needed for attribution (the
 * {@code LlmUsageContext} turn scope is still read by {@code LlmUsageTrackingService}).
 *
 * <p>The response-metadata keys are stamped on the {@code ChatResponse} by
 * {@code RoutingChatModel} / {@code FakeLlmAdvisor}, so the usage advisor knows which
 * provider actually served the call (after failover) and which model it used.
 */
public final class LlmAdvisorContext {

    // ── request (advisor context) keys ──
    public static final String TENANT_ID = "tenantId";
    public static final String USER_ID = "userId";
    public static final String REQUEST_KIND = "requestKind";
    /** An {@link LlmSource}. Absent means {@link LlmSource#PLATFORM_PROXY}. */
    public static final String SOURCE = "source";
    /** {@code RagOptions} of a profile-chat turn (consumed by the RAG advisors on this branch). */
    public static final String RAG_OPTIONS = "ragOptions";

    // ── response context key ──
    /** The {@code LlmResponse} the usage advisor tracked (normalised tokens, provider, model, latency). */
    public static final String LLM_RESPONSE = "im.llmResponse";

    // ── ChatResponseMetadata keys ──
    public static final String META_PROVIDER = "im.provider";
    public static final String META_MODEL = "im.model";
    /** Boolean: apply {@code OpenAiUsage} proxy normalisation (platform OpenAI-protocol providers only, as on main). */
    public static final String META_NORMALISE_USAGE = "im.normaliseUsage";

    public static final String DEFAULT_REQUEST_KIND = "UNSPECIFIED";

    private LlmAdvisorContext() {
    }

    /** Advisor params for one call. Null values are omitted. */
    public static Map<String, Object> params(Long tenantId, Long userId, String requestKind, LlmSource source) {
        Map<String, Object> p = new HashMap<>();
        if (tenantId != null) p.put(TENANT_ID, tenantId);
        if (userId != null) p.put(USER_ID, userId);
        p.put(REQUEST_KIND, requestKind != null ? requestKind : DEFAULT_REQUEST_KIND);
        p.put(SOURCE, source != null ? source : LlmSource.PLATFORM_PROXY);
        return p;
    }

    public static Long tenantId(Map<String, Object> ctx) {
        return ctx.get(TENANT_ID) instanceof Number n ? n.longValue() : null;
    }

    public static Long userId(Map<String, Object> ctx) {
        return ctx.get(USER_ID) instanceof Number n ? n.longValue() : null;
    }

    public static String requestKind(Map<String, Object> ctx) {
        return ctx.get(REQUEST_KIND) instanceof String s ? s : DEFAULT_REQUEST_KIND;
    }

    public static LlmSource source(Map<String, Object> ctx) {
        return ctx.get(SOURCE) instanceof LlmSource s ? s : LlmSource.PLATFORM_PROXY;
    }
}
