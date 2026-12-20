package com.securepay.auth.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;

/**
 * Transactional outbox row: inserted in the same transaction as the state change it describes, relayed to Kafka by
 * {@code OutboxPublisher}. The event id is deterministic per business fact, so a repeat can never create a second row.
 */
@Entity
@Table(name = "outbox_events", uniqueConstraints = @UniqueConstraint(name = "uk_outbox_event_id", columnNames = "eventId"))
public class OutboxEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, updatable = false, length = 64)
    private String eventId;
    @Column(nullable = false, updatable = false)
    private Long aggregateId;
    @Column(nullable = false, updatable = false, length = 40)
    private String eventType;
    @Column(nullable = false, updatable = false, columnDefinition = "TEXT")
    private String payload;
    @Column(nullable = false, updatable = false)
    private Instant createdAt = Instant.now();
    private Instant publishedAt;
    private int attempts;
    private String lastError;

    protected OutboxEvent() {
    }

    public OutboxEvent(String eventId, Long aggregateId, String eventType, String payload) {
        this.eventId = eventId;
        this.aggregateId = aggregateId;
        this.eventType = eventType;
        this.payload = payload;
    }

    public Long getId() { return id; }
    public String getEventId() { return eventId; }
    public Long getAggregateId() { return aggregateId; }
    public String getEventType() { return eventType; }
    public String getPayload() { return payload; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPublishedAt() { return publishedAt; }
    public int getAttempts() { return attempts; }
    public String getLastError() { return lastError; }
}
