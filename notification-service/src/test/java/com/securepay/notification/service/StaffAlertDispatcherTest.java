package com.securepay.notification.service;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.securepay.notification.model.StaffAlert;
import com.securepay.notification.repository.StaffAlertRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

class StaffAlertDispatcherTest {
    private final StaffAlertRepository alerts = mock(StaffAlertRepository.class);
    private final ApproversClient approvers = mock(ApproversClient.class);
    private final JavaMailSender mail = mock(JavaMailSender.class);
    private final StaffAlertDispatcher dispatcher = new StaffAlertDispatcher(alerts, approvers, mail, "noreply@x.test", "http://app.test", 3, 1);

    private StaffAlert alert() {
        return new StaffAlert("funding-9-FUNDING_REQUESTED", "FUNDING_REQUESTED", 9L, "250.00", 12L);
    }

    @Test
    void oneMessageGoesToAllApproversInBccWithALinkToTheRequest() {
        when(approvers.find("FUNDING_APPROVE", 12L)).thenReturn(List.of("a@x.test", "b@x.test"));
        StaffAlert a = alert();
        dispatcher.deliver(a);
        ArgumentCaptor<SimpleMailMessage> m = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(m.capture());
        assertArrayEquals(new String[] {"a@x.test", "b@x.test"}, m.getValue().getBcc());
        assertArrayEquals(new String[] {"noreply@x.test"}, m.getValue().getTo());
        assertTrue(m.getValue().getText().contains("http://app.test/ops/funding?open=9&status=PENDING"));
        assertEquals("SENT", a.getStatus());
    }

    @Test
    void nobodyToTellIsSkippedNotRetriedForever() {
        when(approvers.find("FUNDING_APPROVE", 12L)).thenReturn(List.of());
        StaffAlert a = alert();
        dispatcher.deliver(a);
        verify(mail, never()).send(any(SimpleMailMessage.class));
        assertEquals("SKIPPED", a.getStatus());
    }

    @Test
    void aMailFailureRetriesThenEndsAsFailed() {
        when(approvers.find("FUNDING_APPROVE", 12L)).thenReturn(List.of("a@x.test"));
        doThrow(new MailSendException("down")).when(mail).send(any(SimpleMailMessage.class));
        StaffAlert a = alert();
        dispatcher.deliver(a);
        assertEquals("PENDING", a.getStatus());
        dispatcher.deliver(a);
        dispatcher.deliver(a);
        assertEquals("FAILED", a.getStatus());
        assertEquals(3, a.getAttempts());
    }
}
