package com.interviewme.aichat.springai.byok;

import com.interviewme.aichat.byok.ByokModelSpec;
import org.junit.jupiter.api.Test;
import org.springframework.ai.anthropic.AnthropicChatModel;
import org.springframework.ai.google.genai.GoogleGenAiChatModel;
import org.springframework.ai.openai.OpenAiChatModel;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Spec 053 S-013 — {@link ByokChatModelFactory} and {@link ByokModelCache}: the right model
 * type and provider label per BYOK provider, and the key never in a {@code toString} or a
 * cache key.
 */
class ByokChatModelFactoryTest {

    private static final String KEY = "sk-synthetic-secret-0000";

    private final ByokChatModelFactory factory = new ByokChatModelFactory();

    @Test
    void openai() {
        ByokChatModel m = factory.create(ByokModelSpec.of("openai", null, "gpt-test", KEY));
        assertThat(m.chatModel()).isInstanceOf(OpenAiChatModel.class);
        assertThat(m.provider()).isEqualTo("openai");
        assertThat(m.model()).isEqualTo("gpt-test");
        assertNoKey(m);
    }

    @Test
    void customOpenAi_labelsByBaseUrl_andRequiresIt() {
        assertThat(factory.create(ByokModelSpec.of("custom-openai", "http://llm.example.test/v1", "m", KEY)).provider())
                .isEqualTo("custom-openai");
        assertThat(factory.create(ByokModelSpec.of("custom-openai", "https://api.openai.com/v1", "m", KEY)).provider())
                .isEqualTo("openai");
        assertThatThrownBy(() -> factory.create(ByokModelSpec.of("custom-openai", " ", "m", KEY)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void claude_and_gemini() {
        ByokChatModel claude = factory.create(ByokModelSpec.of("claude", null, "claude-test", KEY));
        assertThat(claude.chatModel()).isInstanceOf(AnthropicChatModel.class);
        assertThat(claude.provider()).isEqualTo("claude");
        assertNoKey(claude);

        ByokChatModel gemini = factory.create(ByokModelSpec.of("gemini", null, "gemini-test", KEY));
        assertThat(gemini.chatModel()).isInstanceOf(GoogleGenAiChatModel.class);
        assertThat(gemini.provider()).isEqualTo("gemini");
        assertNoKey(gemini);
    }

    @Test
    void unknownProvider_isRejected() {
        assertThatThrownBy(() -> factory.create(ByokModelSpec.of("nope", null, "m", "k")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cache_reusesByConfigHash_andKeysCarryNoKeyMaterial() {
        AtomicInteger builds = new AtomicInteger();
        ByokModelCache cache = new ByokModelCache(new CountingFactory(builds));
        ByokModelSpec spec = ByokModelSpec.of("openai", null, "gpt-test", KEY);

        ByokChatModel first = cache.get(spec);
        ByokChatModel second = cache.get(ByokModelSpec.of("openai", null, "gpt-test", KEY));
        cache.get(ByokModelSpec.of("openai", null, "gpt-test", "sk-synthetic-rotated"));

        assertThat(second).isSameAs(first);
        assertThat(builds.get()).isEqualTo(2);
        assertThat(cache.keys()).contains(spec.configHash()).allSatisfy(k -> assertThat(k).doesNotContain(KEY));
    }

    @Test
    void cache_expiresAfterAccess_andIsBounded() {
        MutableClock clock = new MutableClock();
        AtomicInteger builds = new AtomicInteger();
        ByokModelCache cache = new ByokModelCache(new CountingFactory(builds), clock);
        ByokModelSpec spec = ByokModelSpec.of("openai", null, "gpt-test", KEY);

        cache.get(spec);
        clock.advance(ByokModelCache.EXPIRE_AFTER_ACCESS.minusSeconds(1));
        cache.get(spec);
        assertThat(builds.get()).isEqualTo(1);
        clock.advance(ByokModelCache.EXPIRE_AFTER_ACCESS);
        cache.get(spec);
        assertThat(builds.get()).isEqualTo(2);

        for (int i = 0; i < ByokModelCache.MAX_ENTRIES + 25; i++) {
            cache.get(ByokModelSpec.of("openai", null, "gpt-" + i, KEY));
        }
        assertThat(cache.size()).isEqualTo(ByokModelCache.MAX_ENTRIES);
    }

    private static void assertNoKey(ByokChatModel m) {
        assertThat(m.toString()).doesNotContain(KEY);
        assertThat(m.chatModel().toString()).doesNotContain(KEY);
    }

    private static final class CountingFactory extends ByokChatModelFactory {
        private final AtomicInteger builds;

        CountingFactory(AtomicInteger builds) {
            this.builds = builds;
        }

        @Override
        public ByokChatModel create(ByokModelSpec spec) {
            builds.incrementAndGet();
            return super.create(spec);
        }
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
