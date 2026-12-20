package com.securepay.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.domain.OutboxEvent;
import com.securepay.auth.repository.OutboxEventRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class SecurityEventsTest {
    private final OutboxEventRepository outbox = mock(OutboxEventRepository.class);
    private final SecurityEvents events = new SecurityEvents(outbox, new ObjectMapper());

    private static AuthUser user(Long customerId) {
        AuthUser u = new AuthUser("asha", "asha@example.test", "secret-hash", false);
        ReflectionTestUtils.setField(u, "id", 7L);
        u.setCustomerId(customerId);
        return u;
    }

    @Test
    void aCustomerGetsAnEventKeyedByTheirProfileWithNoPersonalData() {
        events.record(SecurityEvents.PASSWORD_CHANGED, user(5L));
        ArgumentCaptor<OutboxEvent> saved = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox).save(saved.capture());
        OutboxEvent e = saved.getValue();
        assertEquals(5L, e.getAggregateId());
        assertEquals("SECURITY_PASSWORD_CHANGED", e.getEventType());
        assertTrue(e.getPayload().contains("\"userId\":5"));
        assertFalse(e.getPayload().contains("asha"));
        assertFalse(e.getPayload().contains("secret-hash"));
    }

    @Test
    void staffWithoutAProfileProduceNoEvent() {
        events.record(SecurityEvents.ACCOUNT_DEACTIVATED, user(null));
        verify(outbox, never()).save(any());
    }

    @Test
    void everyOccurrenceIsItsOwnEvent() {
        events.record(SecurityEvents.PASSWORD_CHANGED, user(5L));
        events.record(SecurityEvents.PASSWORD_CHANGED, user(5L));
        ArgumentCaptor<OutboxEvent> saved = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(outbox, times(2)).save(saved.capture());
        assertNotEquals(saved.getAllValues().get(0).getEventId(), saved.getAllValues().get(1).getEventId());
    }
}
