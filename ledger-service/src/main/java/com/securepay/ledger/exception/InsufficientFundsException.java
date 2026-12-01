package com.securepay.ledger.exception;

import org.springframework.http.HttpStatus;

public class InsufficientFundsException extends BaseException {
    public InsufficientFundsException(String message) {
        super(message, HttpStatus.UNPROCESSABLE_ENTITY, "INSUFFICIENT_FUNDS");
    }
}
