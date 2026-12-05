package com.securepay.payment.model;

import jakarta.persistence.*;

import java.time.Instant;

/** A sensitive operation awaiting a second person's decision (maker-checker). */
@Entity
@Table(name = "approval_requests")
public class ApprovalRequest {
    public static final String PAYMENT_REVERSAL = "PAYMENT_REVERSAL";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, updatable = false, length = 40)
    private String requestType;
    @Column(nullable = false, updatable = false)
    private Long transactionId;
    @Column(nullable = false, updatable = false, length = 200)
    private String reason;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ApprovalStatus status = ApprovalStatus.PENDING;
    @Column(nullable = false, updatable = false, length = 40)
    private String makerId;
    @Column(nullable = false, updatable = false, length = 60)
    private String makerName;
    private String checkerId;
    private String checkerName;
    @Column(length = 200)
    private String decisionNote;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    private Instant decidedAt;
    @Column(nullable = false, updatable = false)
    private Instant expiresAt;

    protected ApprovalRequest() {
    }

    public ApprovalRequest(String requestType, Long transactionId, String reason, String makerId, String makerName, Instant expiresAt) {
        this.requestType = requestType;
        this.transactionId = transactionId;
        this.reason = reason;
        this.makerId = makerId;
        this.makerName = makerName;
        this.expiresAt = expiresAt;
    }

    public Long getId() { return id; }
    public String getRequestType() { return requestType; }
    public Long getTransactionId() { return transactionId; }
    public String getReason() { return reason; }
    public ApprovalStatus getStatus() { return status; }
    public String getMakerId() { return makerId; }
    public String getMakerName() { return makerName; }
    public String getCheckerId() { return checkerId; }
    public String getCheckerName() { return checkerName; }
    public String getDecisionNote() { return decisionNote; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getDecidedAt() { return decidedAt; }
    public Instant getExpiresAt() { return expiresAt; }
}
