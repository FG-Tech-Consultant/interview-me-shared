package com.interviewme.aichat.springai.byok;

import com.interviewme.aichat.byok.ByokModelSpec;

import java.time.Clock;
import java.time.Duration;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Spec 053 S-010 (C3) — bounded cache of BYOK models keyed by
 * {@link ByokModelSpec#configHash()} (a hash of provider, base URL, model and key, so a
 * rotated key is a new entry and the key itself is never a map key). Building a Spring AI
 * model means building an {@code OpenAiApi} / {@code AnthropicApi} / genai {@code Client},
 * so reuse matters more here than on the LangChain4j branch.
 *
 * <p>At most {@value #MAX_ENTRIES} entries (least-recently-used evicted), and an entry
 * unused for {@link #EXPIRE_AFTER_ACCESS} is dropped. Caffeine is not on {@code ai-chat}'s
 * classpath, so this is an access-ordered {@link LinkedHashMap} under a lock.
 */
public class ByokModelCache {

    public static final int MAX_ENTRIES = 200;
    public static final Duration EXPIRE_AFTER_ACCESS = Duration.ofMinutes(10);

    private record Entry(ByokChatModel model, long lastAccessMillis) {
    }

    private final ByokChatModelFactory factory;
    private final Clock clock;
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Entry> eldest) {
            return size() > MAX_ENTRIES;
        }
    };

    public ByokModelCache(ByokChatModelFactory factory) {
        this(factory, Clock.systemUTC());
    }

    ByokModelCache(ByokChatModelFactory factory, Clock clock) {
        this.factory = factory;
        this.clock = clock;
    }

    /** The cached model for {@code spec}, building it on a miss. */
    public ByokChatModel get(ByokModelSpec spec) {
        long now = clock.millis();
        String key = spec.configHash();
        synchronized (entries) {
            evictExpired(now);
            Entry hit = entries.get(key);
            if (hit != null) {
                entries.put(key, new Entry(hit.model(), now));
                return hit.model();
            }
        }
        ByokChatModel built = factory.create(spec);
        synchronized (entries) {
            Entry raced = entries.get(key);
            if (raced != null) {
                return raced.model();
            }
            entries.put(key, new Entry(built, now));
        }
        return built;
    }

    public int size() {
        synchronized (entries) {
            evictExpired(clock.millis());
            return entries.size();
        }
    }

    /** Cache keys (config hashes), for tests: never contains key material. */
    public java.util.Set<String> keys() {
        synchronized (entries) {
            return java.util.Set.copyOf(entries.keySet());
        }
    }

    private void evictExpired(long now) {
        long ttl = EXPIRE_AFTER_ACCESS.toMillis();
        Iterator<Map.Entry<String, Entry>> it = entries.entrySet().iterator();
        while (it.hasNext()) {
            if (now - it.next().getValue().lastAccessMillis() >= ttl) {
                it.remove();
            }
        }
    }
}
