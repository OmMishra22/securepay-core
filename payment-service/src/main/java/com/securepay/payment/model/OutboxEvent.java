package com.securepay.payment.model;

import jakarta.persistence.*;

import java.time.Instant;

@Entity
@Table(name = "outbox_events")
public class OutboxEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, updatable = false, length = 36)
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
