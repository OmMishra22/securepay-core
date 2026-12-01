package com.securepay.ledger.model;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;
import java.time.Instant;

/** Journal header. Immutable: Hibernate never updates it and the database rejects UPDATE/DELETE. */
@Entity
@Immutable
@Table(name = "journals")
public class Journal {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, updatable = false, length = 100)
    private String reference;

    @Column(name = "request_fingerprint", nullable = false, updatable = false, length = 64)
    private String requestFingerprint;

    @Column(name = "journal_type", nullable = false, updatable = false, length = 20)
    private String journalType;

    @Column(nullable = false, updatable = false, length = 3)
    private String currency;

    @Column(updatable = false)
    private String description;

    @Column(name = "reverses_journal_id", updatable = false)
    private Long reversesJournalId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Journal() {
    }

    public Journal(String reference, String requestFingerprint, String journalType, String currency,
                   String description, Long reversesJournalId) {
        this.reference = reference;
        this.requestFingerprint = requestFingerprint;
        this.journalType = journalType;
        this.currency = currency;
        this.description = description;
        this.reversesJournalId = reversesJournalId;
    }

    public Long getId() { return id; }
    public String getReference() { return reference; }
    public String getRequestFingerprint() { return requestFingerprint; }
    public String getJournalType() { return journalType; }
    public String getCurrency() { return currency; }
    public String getDescription() { return description; }
    public Long getReversesJournalId() { return reversesJournalId; }
    public Instant getCreatedAt() { return createdAt; }
}
