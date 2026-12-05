package com.securepay.notification.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Consumer-side view of the payment-service integration event; unknown fields are ignored so producers can evolve. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PaymentEvent(String eventId, String type, Long transactionId, Long fromUserId, Long toUserId,
                           String amount) {
}
