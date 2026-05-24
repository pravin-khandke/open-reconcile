package com.openreconcile.admin;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/** Admin-editable settings with their defaults and per-key validation. */
public enum SettingKey {
    AMOUNT_TOLERANCE("0.00"),
    DATE_WINDOW_DAYS("30"),
    MAX_SPLIT_INVOICES("6"),
    CONFIDENCE_HIGH("0.90"),
    CONFIDENCE_LOW("0.60"),
    ENABLED_CURRENCIES("INR,USD"),
    DEFAULT_CURRENCY("INR"),
    INBOUND_PATH("/data/inbound"),
    OUTBOUND_PATH("/data/outbound"),
    OUTBOUND_FILE_MODE("0640"),
    PLUGIN_PATH("/data/plugins"),
    INBOUND_POLL_SECONDS("30"),
    OCR_LANGUAGE("eng"),
    OCR_LOW_CONFIDENCE("0.70"),
    OCR_ENGINE("TESSERACT"),
    AI_AUDIT_ENABLED("false"),
    AI_AUDIT_MAX_RECORDS("50"),
    RETENTION_DAYS("365");

    private static final Pattern INT = Pattern.compile("\\d{1,9}");
    private static final Pattern OCR_LANG = Pattern.compile("[a-z]{3}(\\+[a-z]{3})*");
    private static final Pattern MODE = Pattern.compile("[0-7]{3,4}");
    private static final Pattern CODE = Pattern.compile("[A-Z]{3}");

    private final String defaultValue;

    SettingKey(String defaultValue) {
        this.defaultValue = defaultValue;
    }

    public boolean isPath() {
        return this == INBOUND_PATH || this == OUTBOUND_PATH || this == PLUGIN_PATH;
    }

    public String defaultValue() {
        return defaultValue;
    }

    /** Returns an error message, or null when the value is valid for this key on its own. */
    public String validate(String value) {
        if (value == null) return "value is required";
        return switch (this) {
            case AMOUNT_TOLERANCE -> {
                BigDecimal d = decimal(value);
                yield d == null || d.signum() < 0 ? "must be a non-negative decimal" : null;
            }
            case DATE_WINDOW_DAYS -> intRange(value, 1, Integer.MAX_VALUE, "a positive integer");
            case MAX_SPLIT_INVOICES -> intRange(value, 1, 10, "an integer from 1 to 10");
            case CONFIDENCE_HIGH, CONFIDENCE_LOW, OCR_LOW_CONFIDENCE -> {
                BigDecimal d = decimal(value);
                yield d == null || d.signum() < 0 || d.compareTo(BigDecimal.ONE) > 0
                        ? "must be a decimal between 0 and 1" : null;
            }
            case ENABLED_CURRENCIES -> validateCurrencyList(value);
            case DEFAULT_CURRENCY -> validCode(value) ? null : "must be a valid uppercase ISO 4217 code";
            case INBOUND_PATH, OUTBOUND_PATH, PLUGIN_PATH -> validatePath(value);
            case OUTBOUND_FILE_MODE -> MODE.matcher(value).matches() ? null : "must be an octal file mode such as 0640";
            case INBOUND_POLL_SECONDS -> intRange(value, 5, 3600, "an integer from 5 to 3600");
            case OCR_LANGUAGE -> OCR_LANG.matcher(value).matches()
                    ? null : "must look like eng or eng+hin (lowercase 3-letter codes)";
            case OCR_ENGINE -> value.equals("TESSERACT") || value.equals("AI")
                    ? null : "must be TESSERACT or AI";
            case AI_AUDIT_ENABLED -> value.equals("true") || value.equals("false")
                    ? null : "must be true or false";
            case AI_AUDIT_MAX_RECORDS -> intRange(value, 1, 500, "an integer from 1 to 500");
            case RETENTION_DAYS -> intRange(value, 1, Integer.MAX_VALUE, "an integer of at least 1");
        };
    }

    public static Set<String> parseCurrencies(String csv) {
        Set<String> out = new java.util.LinkedHashSet<>();
        for (String s : csv.split(",", -1)) out.add(s.trim());
        return out;
    }

    private static BigDecimal decimal(String v) {
        try {
            return new BigDecimal(v.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String intRange(String v, int min, int max, String what) {
        String t = v.trim();
        if (!INT.matcher(t).matches()) return "must be " + what;
        long n = Long.parseLong(t);
        return n < min || n > max ? "must be " + what : null;
    }

    private static boolean validCode(String code) {
        if (!CODE.matcher(code).matches()) return false;
        try {
            Currency.getInstance(code);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String validateCurrencyList(String value) {
        if (value.isBlank()) return "must list at least one currency";
        String[] parts = value.split(",", -1);
        Set<String> seen = new HashSet<>();
        for (String p : parts) {
            if (!validCode(p)) return "'" + p + "' is not a valid uppercase ISO 4217 code";
            if (!seen.add(p)) return "duplicate currency " + p;
        }
        return null;
    }

    private static String validatePath(String value) {
        if (value.isBlank()) return "must not be blank";
        if (value.chars().anyMatch(c -> c < 0x20 || c == 0x7F)) return "must not contain control characters";
        if (value.startsWith(" ") || value.endsWith(" ")) return "must not start or end with a space";
        if (!value.startsWith("/")) return "must be an absolute path";
        for (String seg : value.split("/")) {
            if (seg.equals("..")) return "must not contain '..' segments";
        }
        return null;
    }
}
