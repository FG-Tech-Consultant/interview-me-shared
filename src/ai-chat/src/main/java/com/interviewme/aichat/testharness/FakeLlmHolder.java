package com.interviewme.aichat.testharness;

/**
 * Spec 037 — per-request thread-local carrying the {@link FakeLlmBehavior} selection.
 *
 * <p>Lifecycle: {@code FakeLlmBehaviorFilter} (in {@code sboot}) sets this on entry
 * and clears it in a {@code finally} block on exit. Tests that bypass the filter
 * MUST use try/finally discipline themselves.
 *
 * <p>{@link #current()} returns {@code null} when unset — the {@code LlmRouterService}
 * decorator hook treats null as "no fake selected, call the real client".
 *
 * <p>Defense-in-depth: the {@code FakeLlmBehaviorFilter} is registered with
 * {@code @ConditionalOnProperty(app.test.llm-fake.enabled)}. In PROD (flag false),
 * the filter is never constructed, this holder is never populated, and the
 * decorator's {@code current() != null} check is a no-op.
 */
public final class FakeLlmHolder {

    private static final ThreadLocal<Selection> HOLDER = new ThreadLocal<>();

    private FakeLlmHolder() {
        throw new AssertionError("no instances");
    }

    /**
     * Stores the behavior + slow-ms selection for the current request thread.
     */
    public static void set(FakeLlmBehavior behavior, long slowMs) {
        if (behavior == null) {
            HOLDER.remove();
            return;
        }
        HOLDER.set(new Selection(behavior, slowMs));
    }

    /**
     * Convenience setter when slow-ms is irrelevant (any non-SLOW behavior).
     */
    public static void set(FakeLlmBehavior behavior) {
        set(behavior, 0L);
    }

    /**
     * Returns the current selection or {@code null} when unset.
     * The decorator in {@code LlmRouterService.invoke()} treats null as "real client".
     */
    public static Selection current() {
        return HOLDER.get();
    }

    /**
     * Removes the thread-local entry. MUST be called in a {@code finally} block
     * by every code path that calls {@link #set}.
     */
    public static void clear() {
        HOLDER.remove();
    }

    /**
     * Immutable carrier for the per-request fake selection.
     */
    public record Selection(FakeLlmBehavior behavior, long slowMs) {
    }
}
