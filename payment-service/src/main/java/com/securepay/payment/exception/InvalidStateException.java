package com.securepay.payment.exception;

import org.springframework.http.HttpStatus;

/** The requested operation is not allowed in the payment's current state (HTTP 409). */
public class InvalidStateException extends BaseException {
    public InvalidStateException(String message) {
        super(message, HttpStatus.CONFLICT, "INVALID_PAYMENT_STATE");
    }
}
