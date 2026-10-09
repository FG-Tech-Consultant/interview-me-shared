package com.interviewme.aichat.lc4j.retrieval;

/**
 * Spec 053 L-020 — pgvector literal helpers shared by the store adapters. The literal format
 * ({@code [x,y,...]}) is exactly main's {@code EmbeddingService.floatArrayToString}.
 */
public final class VectorLiterals {

    private VectorLiterals() {
    }

    public static String toLiteral(float[] arr) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < arr.length; i++) {
            if (i > 0) sb.append(",");
            sb.append(arr[i]);
        }
        sb.append("]");
        return sb.toString();
    }

    /** Parses {@code [x,y,...]}; {@code null} when the literal is absent or malformed. */
    public static float[] parse(String literal) {
        if (literal == null) return null;
        String s = literal.trim();
        if (s.startsWith("[")) s = s.substring(1);
        if (s.endsWith("]")) s = s.substring(0, s.length() - 1);
        if (s.isBlank()) return null;
        try {
            String[] parts = s.split(",");
            float[] v = new float[parts.length];
            for (int i = 0; i < parts.length; i++) v[i] = Float.parseFloat(parts[i].trim());
            return v;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Score of the {@code rank}-th row (0-based) of a similarity query: the cosine against the
     * stored vector when it is readable, else a rank-derived value in (0, 1]. Only the ORDER of a
     * lane matters downstream (RRF is rank-based); the score is informative.
     */
    public static double score(float[] query, String stored, int rank) {
        float[] v = parse(stored);
        if (query != null && v != null && v.length == query.length) {
            double dot = 0, na = 0, nb = 0;
            for (int i = 0; i < v.length; i++) {
                dot += query[i] * v[i];
                na += query[i] * query[i];
                nb += v[i] * v[i];
            }
            if (na > 0 && nb > 0) {
                return dot / (Math.sqrt(na) * Math.sqrt(nb));
            }
        }
        return 1.0 / (1 + rank);
    }
}
