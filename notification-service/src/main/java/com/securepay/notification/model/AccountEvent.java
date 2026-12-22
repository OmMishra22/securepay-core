package com.securepay.notification.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** Consumer-side view of the account events published by user-service (funding). Unknown fields are ignored. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AccountEvent(String eventId, String type, Long userId, Long requestId, String amount, String note, String actorId) {
}
