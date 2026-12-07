package com.securepay.user.exception;

import org.springframework.http.HttpStatus;

/** The payment service refused the payment outright, so nothing was created or moved. Carries its reason through. */
public class PaymentRefusedException extends RuntimeException {
    private final HttpStatus status;
    private final String errorCode;

    public PaymentRefusedException(HttpStatus status, String errorCode, String message) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
    }

    public HttpStatus getStatus() { return status; }
    public String getErrorCode() { return errorCode; }
}
