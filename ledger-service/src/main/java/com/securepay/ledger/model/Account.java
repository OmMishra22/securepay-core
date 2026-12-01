package com.securepay.ledger.model;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;

/** Ledger account. {@code balance} is a projection maintained in the same transaction as each posting. */
@Entity
@Table(name = "ledger_accounts")
public class Account {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_ref", nullable = false, updatable = false)
    private String ownerRef;

    @Column(nullable = false, updatable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, updatable = false)
    private AccountType accountType;

    @Column(name = "allow_negative", nullable = false, updatable = false)
    private boolean allowNegative;

    @Column(nullable = false)
    private boolean active = true;

    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal balance = BigDecimal.ZERO;

    @Version
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected Account() {
    }

    public Account(String ownerRef, String currency, AccountType accountType, boolean allowNegative) {
        this.ownerRef = ownerRef;
        this.currency = currency;
        this.accountType = accountType;
        this.allowNegative = allowNegative;
    }

    public Long getId() { return id; }
    public String getOwnerRef() { return ownerRef; }
    public String getCurrency() { return currency; }
    public AccountType getAccountType() { return accountType; }
    public boolean isAllowNegative() { return allowNegative; }
    public boolean isActive() { return active; }
    public BigDecimal getBalance() { return balance; }
    public Instant getCreatedAt() { return createdAt; }

    /** Applies a signed change (credit positive, debit negative). Caller must hold the row lock. */
    public void applyDelta(BigDecimal delta) {
        this.balance = this.balance.add(delta);
    }
}
