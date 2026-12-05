package com.securepay.config.domain;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

import java.time.Instant;

@Entity
@Immutable
@Table(name = "sys_property_history")
public class PropertyHistory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String module;
    @Column(name = "prop_key")
    private String key;
    private String oldValue;
    private String newValue;
    private long version;
    private String requestedBy;
    private String approvedBy;
    private String reason;
    private Instant createdAt = Instant.now();

    protected PropertyHistory() {
    }

    public PropertyHistory(String module, String key, String oldValue, String newValue, long version,
                           String requestedBy, String approvedBy, String reason) {
        this.module = module;
        this.key = key;
        this.oldValue = oldValue;
        this.newValue = newValue;
        this.version = version;
        this.requestedBy = requestedBy;
        this.approvedBy = approvedBy;
        this.reason = reason;
    }

    public Long getId() { return id; }
    public String getModule() { return module; }
    public String getKey() { return key; }
    public String getOldValue() { return oldValue; }
    public String getNewValue() { return newValue; }
    public long getVersion() { return version; }
    public String getRequestedBy() { return requestedBy; }
    public String getApprovedBy() { return approvedBy; }
    public String getReason() { return reason; }
    public Instant getCreatedAt() { return createdAt; }
}
