package com.openreconcile.export;

import java.math.BigDecimal;

/** Cell text rules shared by the writers. */
final class Cells {
    private Cells() {}

    /**
     * Spreadsheet formula injection: text that starts with = + - @ tab or carriage return is prefixed with a
     * single quote so Excel and friends read it as text. Only for text cells, and only in CSV: Excel files keep the
     * original text and set the cell style "quote prefix" instead (see XlsWriter). Numbers and dates are never changed.
     */
    static String safeText(String s) {
        return risky(s) ? "'" + s : s == null ? "" : s;
    }

    /** True when the text starts with a character a spreadsheet may read as a formula. */
    static boolean risky(String s) {
        if (s == null || s.isEmpty()) return false;
        char c = s.charAt(0);
        return c == '=' || c == '+' || c == '-' || c == '@' || c == '\t' || c == '\r';
    }

    /**
     * The exact value as a plain decimal string: no exponent, no grouping, no rounding. Trailing zeros beyond two
     * decimals are dropped (the database keeps four), so 10.1234 stays 10.1234 and 5.0000 becomes 5.00.
     */
    static String plain(BigDecimal v) {
        BigDecimal s = v.stripTrailingZeros();
        if (s.scale() < 2) s = s.setScale(2);
        return s.toPlainString();
    }
}
