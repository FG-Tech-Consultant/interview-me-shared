package com.interviewme.aichat.kit;

import io.github.fhgomes.fhgkit.llm.InMemoryPriceTable;
import io.github.fhgomes.fhgkit.llm.ModelPrice;
import io.github.fhgomes.fhgkit.llm.ModelRef;
import io.github.fhgomes.fhgkit.llm.PriceTable;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * A {@link PriceTable} that answers with the kit's exact match first and, only when
 * the kit says UNKNOWN_MODEL, falls back to the pre-kit <em>lenient</em> lookup of
 * Spec 043: a configured id that is a prefix of the requested model id, or vice
 * versa, in declaration order ({@code claude-sonnet-4} prices {@code claude-sonnet-4-6}).
 *
 * <p><b>Deprecated in spirit, kept on purpose.</b> Prefix matching is how the ledger
 * has priced every versioned model id so far; dropping it in a "no behaviour change"
 * wave would silently flip those rows to {@code priced=false}. The kit's position
 * (README: "exact match on id/alias, never by prefix") is the right one, so
 * <b>wave 2 should replace this class with explicit {@code aliases} in
 * {@code ai.pricing}</b> and delete it. New callers must not depend on it.
 *
 * <p>Because the fallback lives in the table, {@code DefaultCostEstimator} does the
 * arithmetic for both paths and {@code CostEstimate.pricedAs()} always names the
 * entry that was actually applied.
 */
public final class PrefixFallbackPriceTable implements PriceTable {

    private final InMemoryPriceTable delegate;

    public PrefixFallbackPriceTable(InMemoryPriceTable delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public Optional<ModelPrice> lookup(ModelRef model) {
        Objects.requireNonNull(model, "model");
        Optional<ModelPrice> exact = delegate.lookup(model);
        if (exact.isPresent()) {
            return exact;
        }
        return prefixMatch(model.modelId());
    }

    /**
     * Spec 043 lenient match, verbatim: {@code key.startsWith(k) || k.startsWith(key)}
     * over the configured ids in declaration order, both sides trimmed + lower-cased.
     * Aliases are not consulted (there are none until wave 2).
     */
    private Optional<ModelPrice> prefixMatch(String modelId) {
        String key = normalize(modelId);
        for (ModelPrice price : delegate.prices()) {
            String k = normalize(price.id());
            if (key.startsWith(k) || k.startsWith(key)) {
                return Optional.of(price);
            }
        }
        return Optional.empty();
    }

    private static String normalize(String value) {
        return value.trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public String currency() {
        return delegate.currency();
    }

    @Override
    public String source() {
        return delegate.source();
    }

    @Override
    public LocalDate asOf() {
        return delegate.asOf();
    }

    /** The exact-match table underneath (for tests and the eventual wave-2 removal). */
    public InMemoryPriceTable exact() {
        return delegate;
    }

    @Override
    public String toString() {
        return "PrefixFallbackPriceTable[" + delegate + "]";
    }
}
