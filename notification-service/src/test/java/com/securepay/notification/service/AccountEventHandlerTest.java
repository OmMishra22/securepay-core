package com.securepay.notification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.notification.model.NotificationEvent;
import com.securepay.notification.repository.NotificationRepository;
import com.securepay.notification.model.StaffAlert;
import com.securepay.notification.repository.ProcessedEventRepository;
import com.securepay.notification.repository.StaffAlertRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class AccountEventHandlerTest {
    private final ProcessedEventRepository processed = mock(ProcessedEventRepository.class);
    private final NotificationRepository repo = mock(NotificationRepository.class);
    private final StaffAlertRepository alerts = mock(StaffAlertRepository.class);
    private final AccountEventHandler handler = new AccountEventHandler(processed, repo, alerts, new ObjectMapper(), true);

    private static String event(String type, String note) {
        return "{\"eventId\":\"funding-9-" + type + "\",\"type\":\"" + type + "\",\"userId\":5,\"requestId\":9,\"amount\":\"250.00\",\"note\":" + (note == null ? "null" : "\"" + note + "\"") + "}";
    }

    private NotificationEvent saved() {
        ArgumentCaptor<NotificationEvent> c = ArgumentCaptor.forClass(NotificationEvent.class);
        verify(repo).save(c.capture());
        return c.getValue();
    }

    @Test
    void creditedAndRequestedBecomeInboxMessagesQueuedForEmail() {
        assertTrue(handler.handle(event("FUNDING_CREDITED", null)));
        NotificationEvent n = saved();
        assertEquals(5L, n.getUserId());
        assertEquals("250.00 was added to your account.", n.getMessage());
        assertEquals("PENDING", n.getEmailStatus());
    }

    @Test
    void aRejectionCarriesTheReason() {
        handler.handle(event("FUNDING_REJECTED", "Over your limit"));
        assertEquals("Your request to add 250.00 was not approved. Reason: Over your limit", saved().getMessage());
    }

    @Test
    void aRepeatedEventAndUnknownTypesCreateNothing() {
        when(processed.existsById("funding-9-FUNDING_CREDITED")).thenReturn(true);
        assertFalse(handler.handle(event("FUNDING_CREDITED", null)));
        assertFalse(handler.handle(event("SOMETHING_ELSE", null)));
        verify(repo, never()).save(any());
    }

    @Test
    void malformedEventsAreRefusedWithoutRetry() {
        assertThrows(IllegalArgumentException.class, () -> handler.handle("{\"type\":\"FUNDING_CREDITED\"}"));
        assertThrows(IllegalArgumentException.class, () -> handler.handle("not json"));
    }

    @Test
    void securityEventsNeedNoAmountAndSayWhatHappened() {
        handler.handle("{\"eventId\":\"sec-1-x\",\"type\":\"SECURITY_PASSWORD_CHANGED\",\"userId\":5}");
        NotificationEvent n = saved();
        assertTrue(n.getMessage().startsWith("Your password was changed"));
        assertEquals("SECURITY_PASSWORD_CHANGED", n.getType());
    }

    @Test
    void aFundingEventWithoutAnAmountIsStillRefused() {
        assertThrows(IllegalArgumentException.class, () -> handler.handle("{\"eventId\":\"f\",\"type\":\"FUNDING_CREDITED\",\"userId\":5}"));
    }

    @Test
    void aNewMoneyRequestAlsoQueuesOneAlertForApproversExcludingTheRequester() {
        handler.handle("{\"eventId\":\"funding-9-FUNDING_REQUESTED\",\"type\":\"FUNDING_REQUESTED\",\"userId\":5,\"requestId\":9,\"amount\":\"250.00\",\"actorId\":\"12\"}");
        ArgumentCaptor<StaffAlert> c = ArgumentCaptor.forClass(StaffAlert.class);
        verify(alerts).save(c.capture());
        assertEquals(9L, c.getValue().getRequestId());
        assertEquals("250.00", c.getValue().getAmount());
        assertEquals(12L, c.getValue().getExcludeUserId());
    }

    @Test
    void otherEventsAndDuplicatesQueueNoAlert() {
        handler.handle(event("FUNDING_CREDITED", null));
        when(processed.existsById("funding-9-FUNDING_REQUESTED")).thenReturn(true);
        handler.handle(event("FUNDING_REQUESTED", null));
        verify(alerts, never()).save(any());
    }
}
