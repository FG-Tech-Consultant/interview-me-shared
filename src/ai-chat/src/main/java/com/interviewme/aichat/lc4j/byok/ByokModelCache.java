package com.interviewme.aichat.lc4j.byok;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.interviewme.aichat.byok.ByokModelSpec;
import com.interviewme.aichat.lc4j.routing.UsageTrackingChatModelListener;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.chat.listener.ChatModelListener;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * Spec 053 L-010 (C3) — bounded cache of BYOK models: at most {@value #MAX_ENTRIES} entries,
 * evicted {@value #EXPIRE_MINUTES} minutes after last access. Building a LangChain4j model creates
 * an HTTP client, so a user chatting repeatedly reuses one model instead of building one per call.
 *
 * <p>Keyed by {@link ByokModelSpec#configHash()} — a hash of (provider, baseUrl, model, key) —
 * never by the raw key, so the key is not a map key, not in {@code toString()} and not in logs.
 * A key rotation changes the hash and therefore builds a fresh model. Models carry the usage
 * listener (BYOK calls are tracked with source {@code BYOK_USER}).
 */
@Component
public class ByokModelCache {

    static final int MAX_ENTRIES = 200;
    static final int EXPIRE_MINUTES = 10;

    private final Cache<String, ChatModel> cache = Caffeine.newBuilder()
            .maximumSize(MAX_ENTRIES)
            .expireAfterAccess(Duration.ofMinutes(EXPIRE_MINUTES))
            .build();
    private final List<ChatModelListener> listeners;

    public ByokModelCache(UsageTrackingChatModelListener usageListener) {
        this.listeners = usageListener == null ? List.of() : List.of(usageListener);
    }

    /** The cached model for {@code spec}, building it on first use. */
    public ChatModel get(ByokModelSpec spec) {
        return cache.get(spec.configHash(), hash -> ByokChatModelFactory.create(spec, listeners));
    }

    long size() {
        cache.cleanUp();
        return cache.estimatedSize();
    }

    @Override
    public String toString() {
        return "ByokModelCache{entries=" + cache.estimatedSize() + ", keys=configHash}";
    }
}
