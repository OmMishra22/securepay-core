package com.securepay.payment.model;

import java.math.BigDecimal;

public class PaymentResponse {
    private Long transactionId;
    private String status;
    private String message;
    private BigDecimal fromUserBalance;      // Balance of sender after transaction
    private BigDecimal toUserBalance;        // Balance of receiver after transaction
    private String correlationId;        // For idempotency tracking
    private String failureCode;           // set when status is FAILED: why, as a stable code
    private boolean replayed;            // true when an earlier final result is returned for a repeated key

    public PaymentResponse() {
    }

    public PaymentResponse(Long transactionId, String status, String message) {
        this.transactionId = transactionId;
        this.status = status;
        this.message = message;
    }

    public PaymentResponse(Long transactionId, String status, String message, 
                         BigDecimal fromUserBalance, BigDecimal toUserBalance) {
        this.transactionId = transactionId;
        this.status = status;
        this.message = message;
        this.fromUserBalance = fromUserBalance;
        this.toUserBalance = toUserBalance;
    }

    public Long getTransactionId() {
        return transactionId;
    }

    public void setTransactionId(Long transactionId) {
        this.transactionId = transactionId;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public BigDecimal getFromUserBalance() {
        return fromUserBalance;
    }

    public void setFromUserBalance(BigDecimal fromUserBalance) {
        this.fromUserBalance = fromUserBalance;
    }

    public BigDecimal getToUserBalance() {
        return toUserBalance;
    }

    public void setToUserBalance(BigDecimal toUserBalance) {
        this.toUserBalance = toUserBalance;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }

    public String getFailureCode() {
        return failureCode;
    }

    public void setFailureCode(String failureCode) {
        this.failureCode = failureCode;
    }

    public boolean isReplayed() {
        return replayed;
    }

    public void setReplayed(boolean replayed) {
        this.replayed = replayed;
    }
}
