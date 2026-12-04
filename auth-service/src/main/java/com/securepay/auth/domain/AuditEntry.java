package com.securepay.auth.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

import java.time.Instant;

@Entity
@Immutable
@Table(name = "audit_log")
public class AuditEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(updatable = false) private String actor;
    @Column(updatable = false, nullable = false) private String action;
    @Column(updatable = false) private String target;
    @Column(updatable = false, nullable = false) private String outcome;
    @Column(updatable = false, length = 500) private String detail;
    @Column(updatable = false) private String ip;
    @Column(updatable = false, nullable = false) private Instant createdAt = Instant.now();

    protected AuditEntry() {
    }

    public AuditEntry(String actor, String action, String target, String outcome, String detail, String ip) {
        this.actor = actor;
        this.action = action;
        this.target = target;
        this.outcome = outcome;
        this.detail = detail != null && detail.length() > 500 ? detail.substring(0, 500) : detail;
        this.ip = ip;
    }

    public Long getId() { return id; }
    public String getActor() { return actor; }
    public String getAction() { return action; }
    public String getTarget() { return target; }
    public String getOutcome() { return outcome; }
    public String getDetail() { return detail; }
    public String getIp() { return ip; }
    public Instant getCreatedAt() { return createdAt; }
}
