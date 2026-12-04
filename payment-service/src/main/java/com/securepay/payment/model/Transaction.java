package com.securepay.payment.model;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "transactions", indexes = {
    @Index(name = "idx_correlation_id", columnList = "correlationId", unique = true),
    @Index(name = "idx_from_user_id", columnList = "fromUserId"),
    @Index(name = "idx_to_user_id", columnList = "toUserId")
})
public class Transaction {
    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private Long id;
    private Long fromUserId;
    private Long toUserId;
    @jakarta.persistence.Column(nullable = false, precision = 19, scale = 4)
    private java.math.BigDecimal amount;
    @Enumerated(EnumType.STRING)
    private TransactionState state;
    private String correlationId;
    private String failureReason;

    @jakarta.persistence.Column(length = 64)
    private String requestFingerprint;
    private Instant createdAt;
    private Instant updatedAt;

    public Transaction() {
    }

    public Transaction(Long fromUserId, Long toUserId, java.math.BigDecimal amount, String correlationId) {
        this.fromUserId = fromUserId;
        this.toUserId = toUserId;
        this.amount = amount;
        this.correlationId = correlationId;
        this.state = TransactionState.INITIATED;
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getFromUserId() {
        return fromUserId;
    }

    public void setFromUserId(Long fromUserId) {
        this.fromUserId = fromUserId;
    }

    public Long getToUserId() {
        return toUserId;
    }

    public void setToUserId(Long toUserId) {
        this.toUserId = toUserId;
    }

    public java.math.BigDecimal getAmount() {
        return amount;
    }

    public void setAmount(java.math.BigDecimal amount) {
        this.amount = amount;
    }

    public TransactionState getState() {
        return state;
    }

    public void setState(TransactionState state) {
        this.state = state;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public void setCorrelationId(String correlationId) {
        this.correlationId = correlationId;
    }

    public String getRequestFingerprint() {
        return requestFingerprint;
    }

    public void setRequestFingerprint(String requestFingerprint) {
        this.requestFingerprint = requestFingerprint;
    }

    public String getFailureReason() {
        return failureReason;
    }

    public void setFailureReason(String failureReason) {
        this.failureReason = failureReason;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
