package com.securepay.ledger.model;

import com.securepay.ledger.posting.Direction;
import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;
import java.math.BigDecimal;
import java.time.Instant;

/** One line of a journal. Immutable. */
@Entity
@Immutable
@Table(name = "journal_entries")
public class JournalEntry {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "journal_id", nullable = false, updatable = false)
    private Long journalId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private Long accountId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 6)
    private Direction direction;

    @Column(nullable = false, updatable = false, precision = 19, scale = 4)
    private BigDecimal amount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected JournalEntry() {
    }

    public JournalEntry(Long journalId, Long accountId, Direction direction, BigDecimal amount) {
        this.journalId = journalId;
        this.accountId = accountId;
        this.direction = direction;
        this.amount = amount;
    }

    public Long getId() { return id; }
    public Long getJournalId() { return journalId; }
    public Long getAccountId() { return accountId; }
    public Direction getDirection() { return direction; }
    public BigDecimal getAmount() { return amount; }
    public Instant getCreatedAt() { return createdAt; }
}
