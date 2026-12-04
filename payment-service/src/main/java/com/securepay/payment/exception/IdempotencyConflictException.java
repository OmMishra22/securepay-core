package com.securepay.payment.exception;

import org.springframework.http.HttpStatus;

/** The same Idempotency-Key was reused with a different payload (HTTP 422). */
public class IdempotencyConflictException extends BaseException {
    public IdempotencyConflictException(String message) {
        super(message, HttpStatus.UNPROCESSABLE_ENTITY, "IDEMPOTENCY_KEY_REUSED");
    }
}
