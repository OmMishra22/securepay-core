package com.securepay.auth.service;

import java.util.Locale;
import java.util.Set;

/** Pure password rules (no framework dependencies). */
public final class PasswordPolicy {
    static final int MIN_LENGTH = 12;
    private static final Set<String> COMMON = Set.of("password1234", "123456789012", "qwerty123456", "administrator1", "welcome12345");

    private PasswordPolicy() {
    }

    /** Returns the first violated rule, or null if the password is acceptable. */
    public static String violation(String password, String username) {
        if (password == null || password.length() < MIN_LENGTH) {
            return "Password must be at least " + MIN_LENGTH + " characters";
        }
        if (password.length() > 72) {
            return "Password must be at most 72 characters";
        }
        if (password.chars().noneMatch(Character::isUpperCase) || password.chars().noneMatch(Character::isLowerCase)
                || password.chars().noneMatch(Character::isDigit)) {
            return "Password must contain upper-case, lower-case and a digit";
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (username != null && !username.isBlank() && lower.contains(username.toLowerCase(Locale.ROOT))) {
            return "Password must not contain the username";
        }
        if (COMMON.contains(lower)) {
            return "Password is too common";
        }
        return null;
    }

    public static void require(String password, String username) {
        String v = violation(password, username);
        if (v != null) {
            throw ApiException.badRequest("WEAK_PASSWORD", v);
        }
    }
}
