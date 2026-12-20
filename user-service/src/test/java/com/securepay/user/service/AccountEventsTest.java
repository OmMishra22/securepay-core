package com.securepay.user.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.user.model.OutboxEvent;
import com.securepay.user.repository.OutboxEventRepository;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AccountEventsTest {
    @Test
    void theEventIdIsDeterministicAndThePayloadHasNoPersonalData() {
        OutboxEventRepository repo = mock(OutboxEventRepository.class);
        new AccountEvents(repo, new ObjectMapper()).recordFunding("FUNDING_CREDITED", 9L, 5L, new BigDecimal("250.00"), null);
        ArgumentCaptor<OutboxEvent> saved = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(repo).save(saved.capture());
        OutboxEvent e = saved.getValue();
        assertEquals("funding-9-FUNDING_CREDITED", e.getEventId());
        assertEquals(5L, e.getAggregateId());
        assertTrue(e.getPayload().contains("\"amount\":\"250.00\""));
        assertFalse(e.getPayload().toLowerCase().contains("email"));
        assertFalse(e.getPayload().toLowerCase().contains("balance"));
    }
}
