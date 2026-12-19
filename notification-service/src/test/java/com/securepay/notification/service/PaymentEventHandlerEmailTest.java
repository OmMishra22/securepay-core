package com.securepay.notification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.notification.model.NotificationEvent;
import com.securepay.notification.repository.NotificationRepository;
import com.securepay.notification.repository.ProcessedEventRepository;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PaymentEventHandlerEmailTest {
    private static final String EVENT = "{\"eventId\":\"e1\",\"type\":\"PAYMENT_COMPLETED\",\"transactionId\":7,\"fromUserId\":1,\"toUserId\":2,\"amount\":\"10.00\"}";

    private static java.util.List<NotificationEvent> run(boolean emailEnabled) {
        NotificationRepository repo = mock(NotificationRepository.class);
        PaymentEventHandler handler = new PaymentEventHandler(mock(ProcessedEventRepository.class), repo, new ObjectMapper(), emailEnabled);
        handler.handle(EVENT);
        ArgumentCaptor<NotificationEvent> saved = ArgumentCaptor.forClass(NotificationEvent.class);
        verify(repo, times(2)).save(saved.capture());
        return saved.getAllValues();
    }

    @Test
    void withEmailOnBothPartiesAreQueuedForEmail() {
        run(true).forEach(n -> assertEquals("PENDING", n.getEmailStatus()));
    }

    @Test
    void withEmailOffNothingIsQueuedButTheInboxStillWorks() {
        run(false).forEach(n -> assertEquals("NONE", n.getEmailStatus()));
    }
}
