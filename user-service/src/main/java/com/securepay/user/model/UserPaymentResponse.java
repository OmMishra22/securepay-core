package com.securepay.user.model;

public class UserPaymentResponse {
    private Long transactionId;
    private String status;
    private String message;
    private java.math.BigDecimal fromUserBalance;     // Your balance after transaction
    private java.math.BigDecimal toUserBalance;       // Recipient balance after transaction
    private String correlationId;       // For idempotency tracking
    private String failureCode;         // Set when the payment FAILED: why, as a stable code

    public UserPaymentResponse() {
    }

    public UserPaymentResponse(Long transactionId, String status, String message) {
        this.transactionId = transactionId;
        this.status = status;
        this.message = message;
    }

    public UserPaymentResponse(Long transactionId, String status, String message,
                              java.math.BigDecimal fromUserBalance, java.math.BigDecimal toUserBalance) {
        this.transactionId = transactionId;
        this.status = status;
        this.message = message;
        this.fromUserBalance = fromUserBalance;
        this.toUserBalance = toUserBalance;
    }

    public String getFailureCode() {
        return failureCode;
    }

    public void setFailureCode(String failureCode) {
        this.failureCode = failureCode;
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

    public java.math.BigDecimal getFromUserBalance() {
        return fromUserBalance;
    }

    public void setFromUserBalance(java.math.BigDecimal fromUserBalance) {
        this.fromUserBalance = fromUserBalance;
    }

    public java.math.BigDecimal getToUserBalance() {
        return toUserBalance;
    }

    public void setToUserBalance(java.math.BigDecimal toUserBalance) {
        this.toUserBalance = toUserBalance;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }
}
