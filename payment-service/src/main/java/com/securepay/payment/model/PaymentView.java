package com.securepay.payment.model;

import java.math.BigDecimal;
import java.time.Instant;

/** Read model of a payment's saga status (operations visibility). */
public record PaymentView(Long id, Long fromUserId, Long toUserId, BigDecimal amount, String state,
                          String correlationId, String failureReason, String compensationReason, int attemptCount,
                          Instant nextAttemptAt, String lastError, Instant createdAt, Instant updatedAt) {
    public static PaymentView of(Transaction t) {
        return new PaymentView(t.getId(), t.getFromUserId(), t.getToUserId(), t.getAmount(), t.getState().name(),
                t.getCorrelationId(), t.getFailureReason(), t.getCompensationReason(), t.getAttemptCount(),
                t.getNextAttemptAt(), t.getLastError(), t.getCreatedAt(), t.getUpdatedAt());
    }
}
