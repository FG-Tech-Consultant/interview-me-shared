package com.interviewme.aichat.springai.retrieval;

import org.springframework.lang.Nullable;

/** Spec 053 S-020 — cosine over a pgvector literal, for result scores and IN-merges. */
final class VectorMath {

    private VectorMath() {
    }

    /** Cosine of {@code query} and the {@code [x,y,..]} literal, or null when it cannot be parsed. */
    @Nullable
    static Double cosine(float[] query, @Nullable String literal) {
        if (literal == null || query == null) return null;
        String s = literal.trim();
        if (s.startsWith("[")) s = s.substring(1);
        if (s.endsWith("]")) s = s.substring(0, s.length() - 1);
        if (s.isBlank()) return null;
        String[] parts = s.split(",");
        if (parts.length != query.length) return null;
        double dot = 0, na = 0, nb = 0;
        try {
            for (int i = 0; i < parts.length; i++) {
                double b = Double.parseDouble(parts[i].trim());
                dot += query[i] * b;
                na += query[i] * query[i];
                nb += b * b;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        return (na == 0 || nb == 0) ? 0.0 : dot / (Math.sqrt(na) * Math.sqrt(nb));
    }
}
