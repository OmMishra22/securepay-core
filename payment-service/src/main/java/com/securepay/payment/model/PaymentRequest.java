package com.securepay.payment.model;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public class PaymentRequest {

    @NotNull(message = "fromUserId is required")
    @Positive(message = "fromUserId must be positive")
    private Long fromUserId;

    @NotNull(message = "toUserId is required")
    @Positive(message = "toUserId must be positive")
    private Long toUserId;

    /** Exact decimal. Currency-specific precision is enforced again by the ledger. */
    @NotNull(message = "amount is required")
    @DecimalMin(value = "0.0001", message = "amount must be greater than zero")
    @Digits(integer = 15, fraction = 4, message = "amount has too many digits")
    private BigDecimal amount;

    @Size(max = 100, message = "correlationId must be at most 100 characters")
    private String correlationId;

    public Long getFromUserId() { return fromUserId; }
    public void setFromUserId(Long fromUserId) { this.fromUserId = fromUserId; }
    public Long getToUserId() { return toUserId; }
    public void setToUserId(Long toUserId) { this.toUserId = toUserId; }
    public BigDecimal getAmount() { return amount; }
    public void setAmount(BigDecimal amount) { this.amount = amount; }
    public String getCorrelationId() { return correlationId; }
    public void setCorrelationId(String correlationId) { this.correlationId = correlationId; }
}
