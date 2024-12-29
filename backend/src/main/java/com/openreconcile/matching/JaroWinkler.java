package com.openreconcile.matching;

/**
 * Jaro-Winkler similarity in 0..1 with the standard parameters: prefix scale 0.1 and a common prefix
 * of at most 4 characters. Comparison is by code point, so non-BMP characters are not split. Case and
 * punctuation are the caller's concern (see {@link Scorer}).
 */
public final class JaroWinkler {
    private static final double PREFIX_SCALE = 0.1;
    private static final int MAX_PREFIX = 4;
    private static final double BOOST_THRESHOLD = 0.7;

    private JaroWinkler() {}

    /** Returns 0 when either side is null or empty, 1.0 when both are equal and non-empty. */
    public static double similarity(String a, String b) {
        if (a == null || b == null || a.isEmpty() || b.isEmpty()) return 0.0;
        if (a.equals(b)) return 1.0;
        int[] x = a.codePoints().toArray();
        int[] y = b.codePoints().toArray();
        double jaro = jaro(x, y);
        if (jaro < BOOST_THRESHOLD) return jaro;
        int prefix = 0;
        int max = Math.min(MAX_PREFIX, Math.min(x.length, y.length));
        while (prefix < max && x[prefix] == y[prefix]) prefix++;
        return Math.min(1.0, jaro + prefix * PREFIX_SCALE * (1.0 - jaro));
    }

    private static double jaro(int[] x, int[] y) {
        int window = Math.max(0, Math.max(x.length, y.length) / 2 - 1);
        boolean[] mx = new boolean[x.length];
        boolean[] my = new boolean[y.length];
        int matches = 0;
        for (int i = 0; i < x.length; i++) {
            int from = Math.max(0, i - window);
            int to = Math.min(y.length - 1, i + window);
            for (int j = from; j <= to; j++) {
                if (!my[j] && x[i] == y[j]) {
                    mx[i] = true;
                    my[j] = true;
                    matches++;
                    break;
                }
            }
        }
        if (matches == 0) return 0.0;
        int transpositions = 0;
        int k = 0;
        for (int i = 0; i < x.length; i++) {
            if (!mx[i]) continue;
            while (!my[k]) k++;
            if (x[i] != y[k]) transpositions++;
            k++;
        }
        double m = matches;
        return (m / x.length + m / y.length + (m - transpositions / 2.0) / m) / 3.0;
    }
}
