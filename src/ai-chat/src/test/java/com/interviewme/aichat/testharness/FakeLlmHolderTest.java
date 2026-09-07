package com.interviewme.aichat.testharness;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Spec 037 — verifies thread-local isolation guarantees of {@link FakeLlmHolder}.
 *
 * <p>R2 mitigation (thread-local leak across requests): proves that two parallel
 * threads do not see each other's behavior selection.
 */
class FakeLlmHolderTest {

    @AfterEach
    void clear() {
        FakeLlmHolder.clear();
    }

    @Test
    void unset_returnsNull_soDecoratorTreatsAsRealClient() {
        FakeLlmHolder.clear();

        assertThat(FakeLlmHolder.current()).isNull();
    }

    @Test
    void setThenClear_returnsToNull() {
        FakeLlmHolder.set(FakeLlmBehavior.UNAVAILABLE);

        assertThat(FakeLlmHolder.current()).isNotNull();
        assertThat(FakeLlmHolder.current().behavior()).isEqualTo(FakeLlmBehavior.UNAVAILABLE);

        FakeLlmHolder.clear();

        assertThat(FakeLlmHolder.current()).isNull();
    }

    @Test
    void setNullBehavior_clearsHolder() {
        FakeLlmHolder.set(FakeLlmBehavior.OK);
        assertThat(FakeLlmHolder.current()).isNotNull();

        FakeLlmHolder.set(null, 0L);

        assertThat(FakeLlmHolder.current()).isNull();
    }

    @Test
    void setWithSlowMs_carriesValue() {
        FakeLlmHolder.set(FakeLlmBehavior.SLOW, 2_500L);

        FakeLlmHolder.Selection selection = FakeLlmHolder.current();

        assertThat(selection).isNotNull();
        assertThat(selection.behavior()).isEqualTo(FakeLlmBehavior.SLOW);
        assertThat(selection.slowMs()).isEqualTo(2_500L);
    }

    @Test
    void parallelThreads_doNotBleedSelections() throws Exception {
        AtomicReference<FakeLlmBehavior> threadAObserved = new AtomicReference<>();
        AtomicReference<FakeLlmBehavior> threadBObserved = new AtomicReference<>();
        CountDownLatch barrier = new CountDownLatch(2);
        CountDownLatch done = new CountDownLatch(2);

        Thread a = new Thread(() -> {
            try {
                FakeLlmHolder.set(FakeLlmBehavior.UNAVAILABLE);
                barrier.countDown();
                barrier.await();
                threadAObserved.set(FakeLlmHolder.current().behavior());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                FakeLlmHolder.clear();
                done.countDown();
            }
        });
        Thread b = new Thread(() -> {
            try {
                FakeLlmHolder.set(FakeLlmBehavior.GARBAGE);
                barrier.countDown();
                barrier.await();
                threadBObserved.set(FakeLlmHolder.current().behavior());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                FakeLlmHolder.clear();
                done.countDown();
            }
        });

        a.start();
        b.start();
        done.await();

        assertThat(threadAObserved.get()).isEqualTo(FakeLlmBehavior.UNAVAILABLE);
        assertThat(threadBObserved.get()).isEqualTo(FakeLlmBehavior.GARBAGE);
    }
}
