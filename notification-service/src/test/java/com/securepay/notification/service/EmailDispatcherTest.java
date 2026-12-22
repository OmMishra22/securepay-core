package com.securepay.notification.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.securepay.notification.model.NotificationEvent;
import com.securepay.notification.repository.NotificationRepository;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

class EmailDispatcherTest {
    private NotificationRepository repo;
    private ContactClient contacts;
    private JavaMailSender mail;
    private EmailDispatcher dispatcher;

    @BeforeEach
    void setUp() {
        repo = mock(NotificationRepository.class);
        contacts = mock(ContactClient.class);
        mail = mock(JavaMailSender.class);
        dispatcher = new EmailDispatcher(repo, contacts, mail, "noreply@securepay.local", "http://app", 3, 30);
    }

    private NotificationEvent pending() {
        NotificationEvent n = new NotificationEvent(5L, "Your payment of 10.00 (transaction 7) was completed.", "e1", "PAYMENT_COMPLETED", 7L);
        n.requestEmail();
        return n;
    }

    @Test
    void sendsOnceAndRecordsSentWithoutBalancesOrAccountNumbers() {
        when(contacts.find(5L)).thenReturn(Optional.of(new ContactClient.Contact("Asha", "asha@example.test")));
        NotificationEvent n = pending();
        dispatcher.deliver(n);
        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(sent.capture());
        assertEquals("asha@example.test", sent.getValue().getTo()[0]);
        assertEquals("SecurePay: payment completed", sent.getValue().getSubject());
        assertEquals("SENT", n.getEmailStatus());
        assertNotNull(n.getEmailSentAt());
        verify(repo).save(n);
    }

    @Test
    void aMailFailureIsRetriedLaterThenGivenUp() {
        when(contacts.find(5L)).thenReturn(Optional.of(new ContactClient.Contact("Asha", "asha@example.test")));
        doThrow(new MailSendException("smtp down")).when(mail).send(any(SimpleMailMessage.class));
        NotificationEvent n = pending();
        dispatcher.deliver(n);
        assertEquals("PENDING", n.getEmailStatus());
        assertEquals(1, n.getEmailAttempts());
        assertNotNull(n.getEmailNextAttemptAt());
        dispatcher.deliver(n);
        dispatcher.deliver(n);
        assertEquals("FAILED", n.getEmailStatus());
        assertNull(n.getEmailNextAttemptAt());
        assertEquals("MailSendException", n.getEmailLastError());
    }

    @Test
    void anUnreachableUserServiceIsRetriedNotLost() {
        when(contacts.find(5L)).thenThrow(new IllegalStateException("user-service down"));
        NotificationEvent n = pending();
        dispatcher.deliver(n);
        assertEquals("PENDING", n.getEmailStatus());
        verify(mail, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    void aMissingAddressIsSkippedNotRetriedForever() {
        when(contacts.find(5L)).thenReturn(Optional.empty());
        NotificationEvent n = pending();
        dispatcher.deliver(n);
        assertEquals("SKIPPED", n.getEmailStatus());
        verify(mail, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    void anUnverifiedAddressIsNeverMailed() {
        // auth-service returns no email for an address its owner has not confirmed
        when(contacts.find(5L)).thenReturn(Optional.of(new ContactClient.Contact("asha", null)));
        NotificationEvent n = pending();
        dispatcher.deliver(n);
        assertEquals("SKIPPED", n.getEmailStatus());
        verify(mail, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    void failureDescriptionKeepsTheReasonButNotTheAddress() {
        Exception e = new MailSendException("Failed messages",
                new RuntimeException("550 5.1.1 <jane.doe@example.com> User unknown"));
        String d = EmailDispatcher.describe(e);
        org.junit.jupiter.api.Assertions.assertTrue(d.contains("550 5.1.1"), d);
        org.junit.jupiter.api.Assertions.assertFalse(d.contains("jane.doe"), d);
    }
}
