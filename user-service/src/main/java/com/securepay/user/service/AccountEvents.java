package com.securepay.user.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.user.model.OutboxEvent;
import com.securepay.user.repository.OutboxEventRepository;
import java.math.BigDecimal;
import org.springframework.stereotype.Component;

/**
 * Records account events in the outbox. Call it inside the transaction that changes the state, so the event exists
 * if and only if the change committed. The event id is deterministic ("funding-{id}-{TYPE}"), so a retried step can
 * never produce a second event; the unique key on it is the last line of defence.
 */
@Component
public class AccountEvents {
    /** Wire format. Carries ids and the amount only: no names, no email addresses, no balances. */
    public record Payload(String eventId, String type, Long userId, Long requestId, String amount, String note, String actorId) {
    }

    private final OutboxEventRepository outbox;
    private final ObjectMapper json;

    public AccountEvents(OutboxEventRepository outbox, ObjectMapper json) {
        this.outbox = outbox;
        this.json = json;
    }

    public void recordFunding(String type, Long requestId, Long customerId, BigDecimal amount, String note) {
        recordFunding(type, requestId, customerId, amount, note, null);
    }

    /** @param actorId the signed-in user who made the request (an id, not a name), so approvers are not told about their own request */
    public void recordFunding(String type, Long requestId, Long customerId, BigDecimal amount, String note, String actorId) {
        String eventId = "funding-" + requestId + "-" + type;
        try {
            String payload = json.writeValueAsString(new Payload(eventId, type, customerId, requestId, amount.toPlainString(), note, actorId));
            outbox.save(new OutboxEvent(eventId, customerId, type, payload));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialise " + type, e);
        }
    }
}
