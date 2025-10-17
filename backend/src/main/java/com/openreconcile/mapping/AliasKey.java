package com.openreconcile.mapping;

import java.text.Normalizer;
import java.util.Locale;

/**
 * Normalises a payer alias for mapping and lookup: Unicode NFKC, lower case, every run of punctuation or
 * whitespace collapsed to one space and the ends trimmed. So {@code "ACME  Traders, Pvt. Ltd."} and
 * {@code "acme traders pvt ltd"} share the key {@code "acme traders pvt ltd"}.
 *
 * <p>Returns null when fewer than 2 letters or digits remain, or when the key would not fit its column
 * (255 characters). A missing or unusable alias never resolves a customer.
 */
public final class AliasKey {
    static final int MAX_KEY_CHARS = 255;
    private static final int MIN_KEY_CHARS = 2;

    private AliasKey() {}

    public static String of(String alias) {
        if (alias == null) return null;
        String text = Normalizer.normalize(alias, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        boolean pendingSpace = false;
        int i = 0;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetterOrDigit(cp)) {
                if (pendingSpace && out.length() > 0) out.append(' ');
                pendingSpace = false;
                out.appendCodePoint(cp);
            } else {
                pendingSpace = true;
            }
        }
        if (out.length() < MIN_KEY_CHARS || out.length() > MAX_KEY_CHARS) return null;
        return out.toString();
    }
}
