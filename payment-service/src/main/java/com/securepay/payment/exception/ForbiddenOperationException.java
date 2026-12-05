package com.securepay.payment.exception;

import org.springframework.http.HttpStatus;

/** The caller is authenticated and permitted in general, but may not do this specific thing (HTTP 403). */
public class ForbiddenOperationException extends BaseException {
    public ForbiddenOperationException(String errorCode, String message) {
        super(message, HttpStatus.FORBIDDEN, errorCode);
    }
}
