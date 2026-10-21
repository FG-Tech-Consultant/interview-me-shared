package com.interviewme.aichat.observability;

/**
 * Opaque pointer to a trace (and the observation inside it) that outlives the thread that
 * created it. Used to continue a trace from an {@code @Async} worker (RAGAS judge calls) and
 * to attach scores after the turn span has already ended.
 *
 * <p>{@link #NONE} is returned when observability is off or the trace was not sampled; every
 * consumer treats it as "nothing to attach to".
 */
public record TraceRef(String traceId, String observationId) {

    public static final TraceRef NONE = new TraceRef(null, null);

    public boolean isPresent() {
        return traceId != null && !traceId.isBlank();
    }
}
