package com.interviewme.aichat.kit;

import io.github.fhgomes.fhgkit.llm.ModelRef;

/**
 * Builds kit {@link ModelRef}s from the loosely-typed provider/model strings that
 * flow through {@code LlmRouterService}. The kit rejects blank parts; the ledger
 * meters already collapsed those to {@code "unknown"} (Spec 049 {@code safeTag}),
 * so the same placeholder is used here rather than losing the event.
 */
public final class LlmModelRefs {

    /** Placeholder for a blank provider or model id — mirrors the meter tag fallback. */
    public static final String UNKNOWN = "unknown";

    private LlmModelRefs() {
    }

    public static ModelRef of(String provider, String model) {
        return new ModelRef(orUnknown(provider), orUnknown(model));
    }

    /** A model with no meaningful provider (pricing lookups only use the model id). */
    public static ModelRef ofModel(String model) {
        return of(null, model);
    }

    private static String orUnknown(String value) {
        return value == null || value.isBlank() ? UNKNOWN : value;
    }
}
