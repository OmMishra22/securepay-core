package com.securepay.payment.service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** Pure idempotency helpers (no Spring): key format and request fingerprint. */
public final class PaymentIdempotency {

    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{1,100}");

    private PaymentIdempotency() {
    }

    public static boolean isValidKey(String key) {
        return key != null && KEY.matcher(key).matches();
    }

    /**
     * SHA-256 over the business payload. Amounts are normalised so 10, 10.0 and 10.00 produce the same
     * fingerprint: a retry that merely formats the number differently is still the same request.
     */
    public static String fingerprint(Long fromUserId, Long toUserId, BigDecimal amount) {
        String canonical = fromUserId + "|" + toUserId + "|" + amount.stripTrailingZeros().toPlainString();
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
