package com.securepay.auth.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.domain.OutboxEvent;
import com.securepay.auth.repository.OutboxEventRepository;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Records security-relevant account changes in the outbox, inside the transaction that makes the change, so the event
 * exists if and only if the change committed. Only users with a banking profile get events (notifications belong to
 * customers). The payload carries ids and the event type only: no address, no password data.
 */
@Component
public class SecurityEvents {
    public static final String PASSWORD_CHANGED = "SECURITY_PASSWORD_CHANGED";
    public static final String PASSWORD_RESET = "SECURITY_PASSWORD_RESET";
    public static final String ACCOUNT_DEACTIVATED = "SECURITY_ACCOUNT_DEACTIVATED";
    public static final String ACCOUNT_ACTIVATED = "SECURITY_ACCOUNT_ACTIVATED";

    /** Same wire format as the funding events; money fields are absent. */
    public record Payload(String eventId, String type, Long userId, Long requestId, String amount, String note) {
    }

    private final OutboxEventRepository outbox;
    private final ObjectMapper json;

    public SecurityEvents(OutboxEventRepository outbox, ObjectMapper json) {
        this.outbox = outbox;
        this.json = json;
    }

    public void record(String type, AuthUser user) {
        Long customerId = user.getCustomerId();
        if (customerId == null) return;
        // each occurrence is its own event (a password can change many times); the id still deduplicates redelivery
        String eventId = "sec-" + user.getId() + "-" + UUID.randomUUID();
        try {
            outbox.save(new OutboxEvent(eventId, customerId, type, json.writeValueAsString(new Payload(eventId, type, customerId, null, null, null))));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise " + type, e);
        }
    }
}
