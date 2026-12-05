package com.securepay.payment.service;

/** Supplies the current payment policy. Implementations must never invent permissive values. */
public interface PolicyProvider {
    /** @throws PolicyUnavailableException when no policy has ever been obtained. */
    PaymentPolicy current();

    class PolicyUnavailableException extends RuntimeException {
        public PolicyUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
