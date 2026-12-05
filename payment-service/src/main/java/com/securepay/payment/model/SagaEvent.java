package com.securepay.payment.model;

import jakarta.persistence.*;
import org.hibernate.annotations.Immutable;

import java.time.Instant;

/** Append-only history of every saga transition and notable attempt. Never updated. */
@Entity
@Immutable
@Table(name = "saga_events")
public class SagaEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "transaction_id", nullable = false, updatable = false)
    private Long transactionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "from_state", updatable = false, length = 30)
    private TransactionState fromState;

    @Enumerated(EnumType.STRING)
    @Column(name = "to_state", nullable = false, updatable = false, length = 30)
    private TransactionState toState;

    @Column(nullable = false, updatable = false, length = 40)
    private String step;

    @Column(updatable = false, length = 500)
    private String detail;

    /** Authenticated user behind a human-initiated step; null for automatic transitions. */
    @Column(updatable = false, length = 100)
    private String actor;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    protected SagaEvent() {
    }

    public SagaEvent(Long transactionId, TransactionState fromState, TransactionState toState, String step, String detail) {
        this(transactionId, fromState, toState, step, detail, null);
    }

    public SagaEvent(Long transactionId, TransactionState fromState, TransactionState toState, String step, String detail, String actor) {
        this.actor = actor;
        this.transactionId = transactionId;
        this.fromState = fromState;
        this.toState = toState;
        this.step = step;
        this.detail = detail != null && detail.length() > 500 ? detail.substring(0, 500) : detail;
    }

    public Long getId() { return id; }
    public Long getTransactionId() { return transactionId; }
    public TransactionState getFromState() { return fromState; }
    public TransactionState getToState() { return toState; }
    public String getStep() { return step; }
    public String getDetail() { return detail; }
    public String getActor() { return actor; }
    public Instant getCreatedAt() { return createdAt; }
}
