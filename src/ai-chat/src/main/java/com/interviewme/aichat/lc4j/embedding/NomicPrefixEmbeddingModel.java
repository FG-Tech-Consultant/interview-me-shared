package com.interviewme.aichat.lc4j.embedding;

import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;

import java.util.List;
import java.util.Objects;

/**
 * Spec 053 L-011 (C5) — decorator that adds the Nomic task prefix before delegating:
 * {@code "search_query: "} for queries, {@code "search_document: "} for stored content.
 *
 * <p>{@code nomic-embed-text} was trained with these prefixes; dropping one silently lowers
 * recall. On main every caller prepends it by hand; framework code on this branch (retrievers,
 * ingestors) gets one of these instead and never sees raw text. Segment metadata is kept.
 */
public final class NomicPrefixEmbeddingModel implements EmbeddingModel {

    public enum Role {
        QUERY("search_query: "),
        DOCUMENT("search_document: ");

        private final String prefix;

        Role(String prefix) {
            this.prefix = prefix;
        }

        public String prefix() {
            return prefix;
        }
    }

    private final EmbeddingModel delegate;
    private final Role role;

    public NomicPrefixEmbeddingModel(EmbeddingModel delegate, Role role) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.role = Objects.requireNonNull(role, "role");
    }

    public static NomicPrefixEmbeddingModel query(EmbeddingModel delegate) {
        return new NomicPrefixEmbeddingModel(delegate, Role.QUERY);
    }

    public static NomicPrefixEmbeddingModel document(EmbeddingModel delegate) {
        return new NomicPrefixEmbeddingModel(delegate, Role.DOCUMENT);
    }

    public Role role() {
        return role;
    }

    @Override
    public Response<List<Embedding>> embedAll(List<TextSegment> textSegments) {
        List<TextSegment> prefixed = textSegments.stream()
                .map(s -> TextSegment.from(role.prefix() + s.text(), s.metadata()))
                .toList();
        return delegate.embedAll(prefixed);
    }

    @Override
    public int dimension() {
        return delegate.dimension();
    }

    @Override
    public String modelName() {
        return delegate.modelName();
    }
}
