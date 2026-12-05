package com.securepay.notification.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "notifications")
public class NotificationEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "user_id")
    private Long userId;
    private String message;
    @Column(name = "created_at")
    private Instant createdAt;
    @Column(name = "event_id")
    private String eventId;
    private String type;
    @Column(name = "transaction_id")
    private Long transactionId;

    protected NotificationEvent() {
    }

    public NotificationEvent(Long userId, String message, String eventId, String type, Long transactionId) {
        this.userId = userId;
        this.message = message;
        this.eventId = eventId;
        this.type = type;
        this.transactionId = transactionId;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getMessage() { return message; }
    public Instant getCreatedAt() { return createdAt; }
    public String getEventId() { return eventId; }
    public String getType() { return type; }
    public Long getTransactionId() { return transactionId; }
}
