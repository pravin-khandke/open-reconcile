package com.openreconcile.ingest;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.regex.Pattern;

/** Conversions from the raw strings a statement file carries. Never returns null and never guesses. */
public final class NumberDateParsing {
    /** Plain digits, western grouping (1,250,000) or Indian grouping (1,25,000), optional decimals. */
    private static final Pattern NUMBER = Pattern.compile(
            "(\\d+|\\d{1,3}(?:,\\d{3})+|\\d{1,2}(?:,\\d{2})+,\\d{3})?(\\.\\d+)?");

    private NumberDateParsing() {}

    public static BigDecimal parseAmount(String s) {
        return parseAmount(s, 0, null);
    }

    public static BigDecimal parseAmount(String s, int row, String column) {
        String t = s == null ? "" : s.trim();
        if (t.isEmpty()) throw new ImportParseException("amount is empty", row, column);
        boolean negative = false;
        String body = t;
        if (body.startsWith("(") && body.endsWith(")")) {
            negative = true;
            body = body.substring(1, body.length() - 1).trim();
        } else if (body.startsWith("-")) {
            negative = true;
            body = body.substring(1).trim();
        } else if (body.startsWith("+")) {
            body = body.substring(1).trim();
        }
        if (body.isEmpty() || body.equals(".") || !NUMBER.matcher(body).matches()) {
            throw new ImportParseException("cannot parse amount '" + t + "'", row, column);
        }
        BigDecimal value = new BigDecimal(body.replace(",", ""));
        return negative ? value.negate() : value;
    }

    public static LocalDate parseDate(String s, String format) {
        return parseDate(s, format, 0, null);
    }

    public static LocalDate parseDate(String s, String format, int row, String column) {
        String t = s == null ? "" : s.trim();
        if (t.isEmpty()) throw new ImportParseException("date is empty", row, column);
        try {
            return LocalDate.parse(t, formatter(format));
        } catch (DateTimeParseException e) {
            throw new ImportParseException("cannot parse date '" + t + "' with format " + format, row, column, e);
        }
    }

    /** Strict formatter. Year letter y is mapped to u so that 31/02/2025 fails instead of clamping. */
    static DateTimeFormatter formatter(String format) {
        try {
            return DateTimeFormatter.ofPattern(format.replace('y', 'u')).withResolverStyle(ResolverStyle.STRICT);
        } catch (IllegalArgumentException e) {
            throw new ImportParseException("invalid date format '" + format + "'", 0, null, e);
        }
    }
}
