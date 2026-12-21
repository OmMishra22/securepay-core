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
    @Column(name = "read_at")
    private Instant readAt;
    @Column(name = "email_status")
    private String emailStatus = "NONE";
    @Column(name = "email_attempts")
    private int emailAttempts;
    @Column(name = "email_next_attempt_at")
    private Instant emailNextAttemptAt;
    @Column(name = "email_sent_at")
    private Instant emailSentAt;
    @Column(name = "email_last_error")
    private String emailLastError;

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

    public Instant getReadAt() { return readAt; }
    public String getEmailStatus() { return emailStatus; }
    public int getEmailAttempts() { return emailAttempts; }
    public Instant getEmailNextAttemptAt() { return emailNextAttemptAt; }
    public Instant getEmailSentAt() { return emailSentAt; }
    public String getEmailLastError() { return emailLastError; }

    /** Queues this notification for email delivery. */
    public void requestEmail() {
        this.emailStatus = "PENDING";
        this.emailNextAttemptAt = Instant.now();
    }

    public void emailSent(Instant now) {
        this.emailStatus = "SENT";
        this.emailSentAt = now;
        this.emailAttempts++;
        this.emailLastError = null;
    }

    /** A failed attempt: try again later, or give up for good once the attempts are used up. */
    public void emailFailedAttempt(Instant nextAttempt, int maxAttempts, String error) {
        this.emailAttempts++;
        this.emailLastError = error == null ? null : error.substring(0, Math.min(error.length(), 200));
        if (this.emailAttempts >= maxAttempts) {
            this.emailStatus = "FAILED";
            this.emailNextAttemptAt = null;
        } else {
            this.emailNextAttemptAt = nextAttempt;
        }
    }

    /** Nothing to deliver, for example the account no longer exists. */
    public void emailSkipped(String reason) {
        this.emailStatus = "SKIPPED";
        this.emailNextAttemptAt = null;
        this.emailLastError = reason;
    }
}
