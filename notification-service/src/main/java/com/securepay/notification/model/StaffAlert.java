package com.securepay.notification.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

/** A pending "something is waiting for approval" e-mail to everyone who can decide it. */
@Entity
@Table(name = "staff_alerts")
public class StaffAlert {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "event_id", nullable = false, unique = true, length = 80)
    private String eventId;
    @Column(nullable = false, length = 40)
    private String kind;
    @Column(name = "request_id", nullable = false)
    private Long requestId;
    @Column(length = 40)
    private String amount;
    @Column(name = "exclude_user_id")
    private Long excludeUserId;
    @Column(nullable = false, length = 12)
    private String status = "PENDING";
    @Column(nullable = false)
    private int attempts;
    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt = Instant.now();
    @Column(name = "sent_at")
    private Instant sentAt;
    @Column(name = "last_error", length = 255)
    private String lastError;
    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    protected StaffAlert() {
    }

    public StaffAlert(String eventId, String kind, Long requestId, String amount, Long excludeUserId) {
        this.eventId = eventId;
        this.kind = kind;
        this.requestId = requestId;
        this.amount = amount;
        this.excludeUserId = excludeUserId;
    }

    public Long getId() { return id; }
    public String getEventId() { return eventId; }
    public String getKind() { return kind; }
    public Long getRequestId() { return requestId; }
    public String getAmount() { return amount; }
    public Long getExcludeUserId() { return excludeUserId; }
    public String getStatus() { return status; }
    public int getAttempts() { return attempts; }
    public String getLastError() { return lastError; }

    public void sent(Instant at) { status = "SENT"; sentAt = at; lastError = null; }

    public void skipped(String why) { status = "SKIPPED"; lastError = why; }

    public void failedAttempt(Instant retryAt, int maxAttempts, String error) {
        attempts++;
        lastError = error == null ? null : error.substring(0, Math.min(error.length(), 250));
        if (attempts >= maxAttempts) {
            status = "FAILED";
        } else {
            nextAttemptAt = retryAt;
        }
    }
}
