package com.securepay.ledger.exception;

import org.springframework.http.HttpStatus;

/** Duplicate reference with a different payload, double reversal, etc. */
public class ConflictException extends BaseException {
    public ConflictException(String errorCode, String message) {
        super(message, HttpStatus.CONFLICT, errorCode);
    }
}
