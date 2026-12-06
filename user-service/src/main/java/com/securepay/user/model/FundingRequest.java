package com.securepay.user.model;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.Instant;

/** A proposed credit to a customer's account. It is also the durable audit record of who asked, who decided and when. */
@Entity
@Table(name = "funding_requests", indexes = @Index(name = "idx_funding_status", columnList = "status,id"))
public class FundingRequest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, updatable = false)
    private Long customerId;
    @Column(nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;
    @Column(nullable = false, updatable = false, length = 200)
    private String reason;
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private FundingStatus status = FundingStatus.PENDING;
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
    private Instant postedAt;
    @Column(nullable = false, updatable = false)
    private Instant expiresAt;

    protected FundingRequest() {
    }

    public FundingRequest(Long customerId, BigDecimal amount, String reason, String makerId, String makerName, Instant expiresAt) {
        this.customerId = customerId;
        this.amount = amount;
        this.reason = reason;
        this.makerId = makerId;
        this.makerName = makerName;
        this.expiresAt = expiresAt;
    }

    public Long getId() { return id; }
    public Long getCustomerId() { return customerId; }
    public BigDecimal getAmount() { return amount; }
    public String getReason() { return reason; }
    public FundingStatus getStatus() { return status; }
    public String getMakerId() { return makerId; }
    public String getMakerName() { return makerName; }
    public String getCheckerId() { return checkerId; }
    public String getCheckerName() { return checkerName; }
    public String getDecisionNote() { return decisionNote; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getDecidedAt() { return decidedAt; }
    public Instant getPostedAt() { return postedAt; }
    public Instant getExpiresAt() { return expiresAt; }
}
