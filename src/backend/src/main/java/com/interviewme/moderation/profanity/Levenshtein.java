package com.interviewme.moderation.profanity;

/**
 * Capped Levenshtein distance utility — only used to catch trivial l33t-speak
 * substitutions (f@ck, sh1t) where edit distance is exactly 1. Anything past
 * cap returns cap+1 immediately to keep the per-token cost bounded.
 */
public final class Levenshtein {

    private Levenshtein() {}

    /**
     * Returns the Levenshtein distance between {@code a} and {@code b}, but at
     * most {@code cap + 1}. Length-difference shortcut: if |len(a) - len(b)| > cap
     * the strings cannot be within cap edits of each other, so we exit early.
     */
    public static int distance(String a, String b, int cap) {
        if (a == null || b == null) return cap + 1;
        int la = a.length();
        int lb = b.length();
        if (Math.abs(la - lb) > cap) return cap + 1;
        if (la == 0) return lb;
        if (lb == 0) return la;

        int[] prev = new int[lb + 1];
        int[] curr = new int[lb + 1];
        for (int j = 0; j <= lb; j++) prev[j] = j;

        for (int i = 1; i <= la; i++) {
            curr[0] = i;
            int rowMin = curr[0];
            for (int j = 1; j <= lb; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(
                        Math.min(curr[j - 1] + 1, prev[j] + 1),
                        prev[j - 1] + cost
                );
                if (curr[j] < rowMin) rowMin = curr[j];
            }
            if (rowMin > cap) return cap + 1;
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[lb];
    }
}
