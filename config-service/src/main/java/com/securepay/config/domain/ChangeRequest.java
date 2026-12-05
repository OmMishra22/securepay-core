package com.securepay.config.domain;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "config_change_requests")
public class ChangeRequest {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(updatable = false) private String module;
    @Column(name = "prop_key", updatable = false) private String key;
    @Column(updatable = false) private String newValue;
    @Column(updatable = false) private long baseVersion;
    @Column(updatable = false) private String reason;
    @Enumerated(EnumType.STRING) private ChangeStatus status = ChangeStatus.PENDING;
    @Column(updatable = false) private String makerId;
    @Column(updatable = false) private String makerName;
    private String checkerId;
    private String checkerName;
    private String decisionNote;
    @Column(updatable = false) private Instant createdAt = Instant.now();
    private Instant decidedAt;
    @Column(updatable = false) private Instant expiresAt;

    protected ChangeRequest() {
    }

    public ChangeRequest(String module, String key, String newValue, long baseVersion, String reason,
                         String makerId, String makerName, Instant expiresAt) {
        this.module = module;
        this.key = key;
        this.newValue = newValue;
        this.baseVersion = baseVersion;
        this.reason = reason;
        this.makerId = makerId;
        this.makerName = makerName;
        this.expiresAt = expiresAt;
    }

    public Long getId() { return id; }
    public String getModule() { return module; }
    public String getKey() { return key; }
    public String getNewValue() { return newValue; }
    public long getBaseVersion() { return baseVersion; }
    public String getReason() { return reason; }
    public ChangeStatus getStatus() { return status; }
    public String getMakerId() { return makerId; }
    public String getMakerName() { return makerName; }
    public String getCheckerId() { return checkerId; }
    public String getCheckerName() { return checkerName; }
    public String getDecisionNote() { return decisionNote; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getDecidedAt() { return decidedAt; }
    public Instant getExpiresAt() { return expiresAt; }
}
