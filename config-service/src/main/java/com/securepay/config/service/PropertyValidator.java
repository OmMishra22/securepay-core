package com.securepay.config.service;

import com.securepay.config.domain.ValueType;

import java.math.BigDecimal;

/** Pure value validation/normalisation (no framework dependencies). Returns the canonical text to store. */
public final class PropertyValidator {
    private PropertyValidator() {
    }

    public static String normalize(ValueType type, String raw, BigDecimal min, BigDecimal max) {
        if (raw == null || raw.isBlank()) {
            throw bad("Value must not be blank");
        }
        String v = raw.trim();
        switch (type) {
            case BOOLEAN:
                if (v.equalsIgnoreCase("true") || v.equalsIgnoreCase("false")) {
                    return v.toLowerCase();
                }
                throw bad("Value must be 'true' or 'false'");
            case INT: {
                long n;
                try {
                    n = Long.parseLong(v);
                } catch (NumberFormatException e) {
                    throw bad("Value must be a whole number");
                }
                checkRange(new BigDecimal(n), min, max);
                return Long.toString(n);
            }
            case DECIMAL: {
                BigDecimal d;
                try {
                    d = new BigDecimal(v);
                } catch (NumberFormatException e) {
                    throw bad("Value must be a decimal number");
                }
                if (d.stripTrailingZeros().scale() > 4) {
                    throw bad("At most 4 decimal places are allowed");
                }
                checkRange(d, min, max);
                return d.setScale(Math.max(2, Math.min(4, d.stripTrailingZeros().scale())), java.math.RoundingMode.UNNECESSARY).toPlainString();
            }
            default:
                if (v.length() > 500) {
                    throw bad("Value is too long");
                }
                return v;
        }
    }

    private static void checkRange(BigDecimal n, BigDecimal min, BigDecimal max) {
        if (min != null && n.compareTo(min) < 0) {
            throw bad("Value must be at least " + min.stripTrailingZeros().toPlainString());
        }
        if (max != null && n.compareTo(max) > 0) {
            throw bad("Value must be at most " + max.stripTrailingZeros().toPlainString());
        }
    }

    private static ApiException bad(String message) {
        return ApiException.badRequest("INVALID_VALUE", message);
    }
}
