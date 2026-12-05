package com.securepay.payment.model;

import java.time.Instant;

/** Integration event published to Kafka. eventId is the consumers' idempotency key. */
public record PaymentEvent(String eventId, String type, Long transactionId, String correlationId, Long fromUserId,
                           Long toUserId, String amount, String failureReason, Instant occurredAt) {
    public static final String COMPLETED = "PAYMENT_COMPLETED";
    public static final String FAILED = "PAYMENT_FAILED";
    public static final String REVERSED = "PAYMENT_REVERSED";
    public static final String NEEDS_REVIEW = "PAYMENT_NEEDS_REVIEW";
}
