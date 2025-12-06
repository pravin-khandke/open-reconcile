package com.openreconcile.admin;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/** Password rules for accounts made or reset through the admin API. */
public final class PasswordPolicy {
    public static final int MIN_LENGTH = 12;
    /** BCrypt only uses the first 72 bytes: a longer password would silently be cut, so it is refused. */
    static final int MAX_BYTES = 72;

    private static final Set<String> COMMON = Set.of(
            "password1234", "password12345", "password123456", "passw0rd1234", "changeme1234", "changeme12345",
            "123456789012", "1234567890123", "12345678901234", "111111111111", "000000000000", "qwertyuiop12",
            "qwerty123456", "abcdefghijkl", "administrator", "adminadmin12", "admin1234567", "welcome12345",
            "letmein123456", "iloveyou1234", "passwordpassword", "openreconcile", "reconcile1234", "changeitnow12");

    private PasswordPolicy() {}

    /** A message for the first broken rule, or null when the password is acceptable. */
    public static String check(String password, String username) {
        if (password == null || password.strip().isEmpty()) return "password must not be blank";
        if (password.codePointCount(0, password.length()) < MIN_LENGTH) return "password must have at least " + MIN_LENGTH + " characters";
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) return "password must be at most " + MAX_BYTES + " bytes (UTF-8)";
        if (username != null && password.strip().equalsIgnoreCase(username.strip())) return "password must not equal the username";
        if (COMMON.contains(password.strip().toLowerCase(Locale.ROOT))) return "password is too common";
        return null;
    }
}
