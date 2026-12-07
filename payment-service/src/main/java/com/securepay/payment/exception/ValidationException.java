package com.securepay.payment.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

/**
 * Thrown when input validation fails (invalid amount, missing fields, etc.)
 */
@ResponseStatus(HttpStatus.BAD_REQUEST)
public class ValidationException extends BaseException {

    public ValidationException(String message) {
        super(message, HttpStatus.BAD_REQUEST, "VALIDATION_ERROR");
    }

    /** A specific, machine-readable refusal reason (e.g. AMOUNT_ABOVE_MAXIMUM) so clients can explain it. */
    public ValidationException(String errorCode, String message) {
        super(message, HttpStatus.BAD_REQUEST, errorCode);
    }
}
