package com.openreconcile.mapping;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a MICR line into the key a mapping is stored and looked up by.
 *
 * <p>A US check MICR is routing number (9 digits), account number and check number. The check number changes
 * with every check, so the key is {@code US:routing:account} and a mapping made from one check identifies the
 * next check of the same account. A MICR line with only the routing number uses the routing number alone.
 *
 * <p>An Indian check MICR as read by {@link com.openreconcile.ingest.ocr.CheckExtractor} is the 6 digit cheque
 * number, the 9 digit bank and branch code and a transaction code. The bank and branch code is shared by every
 * customer of that branch, so it cannot identify a customer on its own. The whole digit sequence is kept as
 * {@code RAW:digits}; such a mapping identifies the same check again but not another check of the customer.
 * A payer alias is the way to map an Indian customer across checks.
 *
 * <p>Returns null when there are fewer than 6 digits or the key would not fit its column (128 characters).
 */
public final class MicrKey {
    static final int MAX_KEY_CHARS = 128;
    private static final int MIN_DIGITS = 6;

    private MicrKey() {}

    public static String of(String micr) {
        if (micr == null) return null;
        List<String> groups = new ArrayList<>();
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < micr.length(); i++) {
            char c = micr.charAt(i);
            if (c >= '0' && c <= '9') {
                digits.append(c);
            } else if (digits.length() > 0) {
                groups.add(digits.toString());
                digits.setLength(0);
            }
        }
        if (digits.length() > 0) groups.add(digits.toString());
        if (groups.isEmpty()) return null;
        String key;
        if (groups.get(0).length() == 9) {
            String account = groups.size() >= 2 ? groups.get(1) : "";
            key = account.isEmpty() ? "US:" + groups.get(0) : "US:" + groups.get(0) + ":" + account;
        } else {
            StringBuilder all = new StringBuilder();
            for (String g : groups) all.append(g);
            if (all.length() < MIN_DIGITS) return null;
            key = "RAW:" + all;
        }
        return key.length() <= MAX_KEY_CHARS ? key : null;
    }
}
