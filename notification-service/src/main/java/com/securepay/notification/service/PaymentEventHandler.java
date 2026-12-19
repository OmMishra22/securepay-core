package com.securepay.notification.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.notification.model.NotificationEvent;
import com.securepay.notification.model.PaymentEvent;
import com.securepay.notification.model.ProcessedEvent;
import com.securepay.notification.repository.NotificationRepository;
import com.securepay.notification.repository.ProcessedEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns payment integration events into notifications. Delivery from Kafka is at-least-once, so the handler is
 * idempotent: the event id is recorded in the same transaction as the notifications it creates, and an event that
 * was already recorded is skipped. A malformed message throws IllegalArgumentException, which the listener's error
 * handler treats as non-retryable and sends straight to the dead-letter topic.
 */
@Service
public class PaymentEventHandler {
    private static final Logger log = LoggerFactory.getLogger(PaymentEventHandler.class);

    private final ProcessedEventRepository processed;
    private final NotificationRepository notifications;
    private final ObjectMapper json;
    private final boolean emailEnabled;

    public PaymentEventHandler(ProcessedEventRepository processed, NotificationRepository notifications, ObjectMapper json,
                               @org.springframework.beans.factory.annotation.Value("${notification.email.enabled:false}") boolean emailEnabled) {
        this.processed = processed;
        this.notifications = notifications;
        this.json = json;
        this.emailEnabled = emailEnabled;
    }

    /** @return true if the event was applied, false if it was a duplicate or of a type with no notification. */
    @Transactional
    public boolean handle(String payload) {
        PaymentEvent event = parse(payload);
        if (processed.existsById(event.eventId())) {
            log.info("Skipping duplicate event {}", event.eventId());
            return false;
        }
        processed.save(new ProcessedEvent(event.eventId(), event.type())); // PK is the last line of defence against races
        switch (event.type()) {
            case "PAYMENT_COMPLETED" -> {
                add(event, event.fromUserId(), "Your payment of " + event.amount() + " (transaction " + event.transactionId() + ") was completed.");
                add(event, event.toUserId(), "You received " + event.amount() + " (transaction " + event.transactionId() + ").");
            }
            case "PAYMENT_FAILED" ->
                    add(event, event.fromUserId(), "Your payment of " + event.amount() + " (transaction " + event.transactionId() + ") could not be completed. No money was moved.");
            case "PAYMENT_REVERSED" -> {
                add(event, event.fromUserId(), "Payment " + event.transactionId() + " of " + event.amount() + " was reversed and refunded to you.");
                add(event, event.toUserId(), "Payment " + event.transactionId() + " of " + event.amount() + " was reversed.");
            }
            case "PAYMENT_NEEDS_REVIEW" ->
                    add(event, event.fromUserId(), "Payment " + event.transactionId() + " is taking longer than expected and is being reviewed by our team.");
            default -> {
                log.warn("No notification defined for event type {} (event {})", event.type(), event.eventId());
                return false;
            }
        }
        return true;
    }

    private void add(PaymentEvent e, Long userId, String message) {
        if (userId != null) {
            NotificationEvent n = new NotificationEvent(userId, message, e.eventId(), e.type(), e.transactionId());
            if (emailEnabled) n.requestEmail();
            notifications.save(n);
        }
    }

    private PaymentEvent parse(String payload) {
        try {
            PaymentEvent e = json.readValue(payload, PaymentEvent.class);
            if (e.eventId() == null || e.eventId().isBlank() || e.type() == null || e.transactionId() == null) {
                throw new IllegalArgumentException("Event is missing eventId, type or transactionId");
            }
            return e;
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Unreadable payment event", ex);
        }
    }
}
