package com.securepay.payment.service;

/** Turns the internal reason a payment was rejected into a customer-safe code and message. No internal IDs leak. */
final class FailureReasons {
    record Reason(String code, String message) {
    }

    private FailureReasons() {
    }

    static Reason classify(String rawReason) {
        if (rawReason != null && rawReason.contains("INSUFFICIENT_FUNDS")) {
            return new Reason("INSUFFICIENT_FUNDS",
                    "Insufficient balance: your account does not have enough money for this payment. Nothing was taken from your account.");
        }
        return new Reason("PAYMENT_REJECTED",
                "The bank could not complete this payment. Nothing was taken from your account.");
    }
}
