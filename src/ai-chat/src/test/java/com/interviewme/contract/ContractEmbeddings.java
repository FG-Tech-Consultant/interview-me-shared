package com.interviewme.contract;

import java.util.Locale;
import java.util.Set;

/**
 * Spec 053 REQ-006 — a deterministic toy embedding for the RAG contract tests:
 * lower-cased word tokens hashed into {@link #DIMENSION} buckets, L2-normalised. Similar
 * texts get a high cosine, unrelated texts a low one, and it is identical on every JVM
 * ({@link String#hashCode()} is specified). No model, no network.
 *
 * <p>Also holds the token helpers the in-memory lexical (BM25-like) lane uses, so the
 * fixtures of every branch tokenise the same way.
 */
public final class ContractEmbeddings {

    /** Same width as the production pgvector columns. */
    public static final int DIMENSION = 768;

    /** English stop words the in-memory lexical lane ignores (Postgres 'english' config drops them too). */
    public static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "the", "at", "for", "of", "in", "on", "and", "or", "to", "is", "are", "was",
            "what", "which", "who", "how", "does", "do", "did", "with", "about", "has", "have", "their");

    private ContractEmbeddings() {
    }

    public static float[] embed(String text) {
        float[] v = new float[DIMENSION];
        for (String token : tokens(text)) {
            v[Math.floorMod(token.hashCode(), DIMENSION)] += 1f;
        }
        double norm = 0;
        for (float x : v) norm += x * x;
        norm = Math.sqrt(norm);
        if (norm > 0) {
            for (int i = 0; i < v.length; i++) v[i] = (float) (v[i] / norm);
        }
        return v;
    }

    public static double cosine(float[] a, float[] b) {
        double dot = 0, na = 0, nb = 0;
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            dot += a[i] * b[i];
            na += a[i] * a[i];
            nb += b[i] * b[i];
        }
        return (na == 0 || nb == 0) ? 0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
    }

    /** Lower-cased letter/digit runs. */
    public static String[] tokens(String text) {
        if (text == null || text.isBlank()) return new String[0];
        return text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+");
    }

    /** Number of distinct non-stop-word query tokens present in {@code text} (0 = no lexical hit). */
    public static int lexicalOverlap(String query, String text) {
        Set<String> docTokens = new java.util.HashSet<>(java.util.Arrays.asList(tokens(text)));
        int hits = 0;
        for (String t : new java.util.LinkedHashSet<>(java.util.Arrays.asList(tokens(query)))) {
            if (t.isEmpty() || STOP_WORDS.contains(t)) continue;
            if (docTokens.contains(t)) hits++;
        }
        return hits;
    }

    /** Parses the pgvector literal {@code [x,y,...]} the services pass to the repositories. */
    public static float[] parseVector(String literal) {
        String s = literal.trim();
        if (s.startsWith("[")) s = s.substring(1);
        if (s.endsWith("]")) s = s.substring(0, s.length() - 1);
        if (s.isBlank()) return new float[0];
        String[] parts = s.split(",");
        float[] v = new float[parts.length];
        for (int i = 0; i < parts.length; i++) v[i] = Float.parseFloat(parts[i].trim());
        return v;
    }
}
