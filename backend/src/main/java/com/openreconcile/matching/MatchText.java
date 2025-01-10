package com.openreconcile.matching;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Text normalisation shared by {@link CandidateFinder} and {@link Scorer}. All inputs may be null. */
final class MatchText {
    /** Narration and payer text beyond this length is ignored, so one huge field cannot cost time. */
    static final int MAX_TEXT_CHARS = 2000;
    /** Whitespace separated words of a narration that are considered as invoice number candidates. */
    static final int MAX_WORDS = 60;
    /** UTR and cheque numbers: 3 characters or more. */
    static final int MIN_KEY_CHARS = 3;
    /** Narration words taken as invoice numbers: 4 characters or more, with a digit. Joined runs need 6. */
    static final int MIN_REFERENCE_CHARS = 4;
    static final int MIN_JOINED_REFERENCE_CHARS = 6;

    private static final Pattern NON_KEY = Pattern.compile("[^a-z0-9]");
    private static final Pattern NON_NAME = Pattern.compile("[^\\p{L}\\p{N}\\p{M}]+");
    private static final Pattern WORD_SPLIT = Pattern.compile("[\\s,;:()\\[\\]{}\"'|]+");
    private static final Set<String> COMPANY_SUFFIXES = Set.of(
            "inc", "llc", "ltd", "pvt", "private", "limited", "corp", "corporation", "co", "company",
            "llp", "plc", "incorporated");

    private MatchText() {}

    static String clip(String s) {
        if (s == null) return "";
        return s.length() > MAX_TEXT_CHARS ? s.substring(0, MAX_TEXT_CHARS) : s;
    }

    /**
     * Lower case and keep only a-z and 0-9. This is the Java twin of the SQL expression
     * {@code regexp_replace(lower(number), '[^a-z0-9]', '', 'g')} that the invoice number index uses.
     */
    static String key(String s) {
        if (s == null) return "";
        return NON_KEY.matcher(s.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    /** Lower case words of a name, punctuation removed, company suffixes dropped (kept if nothing else is left). */
    static List<String> nameTokens(String name) {
        String cleaned = NON_NAME.matcher(clip(name).toLowerCase(Locale.ROOT)).replaceAll(" ").trim();
        if (cleaned.isEmpty()) return List.of();
        List<String> all = Arrays.asList(cleaned.split(" "));
        List<String> kept = new ArrayList<>();
        for (String t : all) if (!COMPANY_SUFFIXES.contains(t)) kept.add(t);
        return kept.isEmpty() ? all : kept;
    }

    static String normalizedName(String name) {
        return String.join(" ", nameTokens(name));
    }

    /**
     * Normalised keys of everything in a narration that could be an invoice number: each word, and
     * each run of 2 or 3 adjacent words joined (so "INV 1001" and "INV - 1001" match "INV-1001").
     * Singles come first. Words are split on whitespace and a few brackets only, so separators inside a
     * reference such as {@code INV/2024/001} survive and are removed by {@link #key}.
     */
    static Set<String> referenceCandidates(String narration) {
        Set<String> out = new LinkedHashSet<>();
        String[] words = WORD_SPLIT.split(clip(narration));
        int n = Math.min(words.length, MAX_WORDS);
        for (int i = 0; i < n; i++) add(out, key(words[i]), MIN_REFERENCE_CHARS);
        for (int len = 2; len <= 3; len++) {
            for (int i = 0; i + len <= n; i++) {
                StringBuilder sb = new StringBuilder();
                for (int j = i; j < i + len; j++) sb.append(key(words[j]));
                add(out, sb.toString(), MIN_JOINED_REFERENCE_CHARS);
            }
        }
        return out;
    }

    private static void add(Set<String> out, String k, int minChars) {
        if (k.length() >= minChars && k.length() <= 64 && k.chars().anyMatch(Character::isDigit)) out.add(k);
    }

    static int levenshtein(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[b.length()];
    }
}
