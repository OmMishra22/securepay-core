package com.securepay.payment.exception;

import org.springframework.http.HttpStatus;

/** The operation is refused right now, by policy or a missing dependency, without any side effect (HTTP 503). */
public class ServiceUnavailableException extends BaseException {
    public ServiceUnavailableException(String message) {
        super(message, HttpStatus.SERVICE_UNAVAILABLE, "SERVICE_UNAVAILABLE");
    }

    public ServiceUnavailableException(String errorCode, String message) {
        super(message, HttpStatus.SERVICE_UNAVAILABLE, errorCode);
    }
}
