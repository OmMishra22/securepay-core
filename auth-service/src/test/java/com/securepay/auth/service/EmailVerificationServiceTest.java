package com.securepay.auth.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.domain.EmailVerificationToken;
import com.securepay.auth.repository.AuthUserRepository;
import com.securepay.auth.repository.EmailVerificationTokenRepository;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

class EmailVerificationServiceTest {
    private AuthUserRepository users;
    private EmailVerificationTokenRepository tokens;
    private JavaMailSender mail;
    private EmailVerificationService service;
    private AuthUser user;

    @BeforeEach
    void setUp() {
        users = mock(AuthUserRepository.class);
        tokens = mock(EmailVerificationTokenRepository.class);
        mail = mock(JavaMailSender.class);
        service = new EmailVerificationService(users, tokens, mail, mock(AuditService.class), true, "noreply@x", "http://app/", 24, 60);
        user = new AuthUser("asha", "asha@example.test", "hash", false);
        ReflectionTestUtils.setField(user, "id", 5L);
        when(users.findById(5L)).thenReturn(Optional.of(user));
    }

    private String sentToken() {
        ArgumentCaptor<SimpleMailMessage> m = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(m.capture());
        assertEquals("asha@example.test", m.getValue().getTo()[0]);
        String text = m.getValue().getText();
        return text.substring(text.indexOf("token=") + 6).split("\\s")[0];
    }

    @Test
    void theLinkIsMailedOnlyToTheAddressAndOnlyItsHashIsStored() {
        service.sendBestEffort(user);
        String token = sentToken();
        ArgumentCaptor<EmailVerificationToken> saved = ArgumentCaptor.forClass(EmailVerificationToken.class);
        verify(tokens).save(saved.capture());
        assertEquals(EmailVerificationService.hash(token), saved.getValue().getTokenHash());
        assertFalse(saved.getValue().getTokenHash().contains(token));
        assertTrue(token.length() >= 43, "256-bit token");
        verify(tokens).retireOpenTokens(anyLong(), any());
    }

    @Test
    void redeemingMarksTheAddressVerifiedAndABadOrUsedLinkIsRefusedTheSameWay() {
        EmailVerificationToken t = new EmailVerificationToken(5L, EmailVerificationService.hash("good"), Instant.now(), Instant.now().plusSeconds(60));
        ReflectionTestUtils.setField(t, "id", 1L);
        when(tokens.findByTokenHash(EmailVerificationService.hash("good"))).thenReturn(Optional.of(t));
        when(tokens.redeem(anyLong(), any())).thenReturn(1, 0);
        service.verify("good", "1.2.3.4");
        assertTrue(user.isEmailVerified());
        user = new AuthUser("asha", "asha@example.test", "hash", false);
        when(users.findById(5L)).thenReturn(Optional.of(user));
        var reused = assertThrows(ApiException.class, () -> service.verify("good", "ip"));   // second redeem loses the update
        var unknown = assertThrows(ApiException.class, () -> service.verify("nope", "ip"));
        assertEquals(reused.getMessage(), unknown.getMessage());
        assertFalse(user.isEmailVerified());
    }

    @Test
    void anExpiredLinkIsRefused() {
        EmailVerificationToken t = new EmailVerificationToken(5L, EmailVerificationService.hash("old"), Instant.now().minusSeconds(100), Instant.now().minusSeconds(1));
        when(tokens.findByTokenHash(EmailVerificationService.hash("old"))).thenReturn(Optional.of(t));
        assertThrows(ApiException.class, () -> service.verify("old", "ip"));
        verify(tokens, never()).redeem(anyLong(), any());
    }

    @Test
    void resendIsThrottledAndRefusedOnceVerified() {
        EmailVerificationToken recent = new EmailVerificationToken(5L, "h", Instant.now().minusSeconds(5), Instant.now().plusSeconds(60));
        when(tokens.findFirstByUserIdOrderByIdDesc(5L)).thenReturn(Optional.of(recent));
        assertEquals(429, assertThrows(ApiException.class, () -> service.resend(5L)).status().value());
        verify(mail, never()).send(any(SimpleMailMessage.class));
        user.markEmailVerified(Instant.now());
        assertEquals(409, assertThrows(ApiException.class, () -> service.resend(5L)).status().value());
    }

    @Test
    void nothingIsSentWhenEmailIsNotConfigured() {
        service = new EmailVerificationService(users, tokens, mail, mock(AuditService.class), false, "n", "http://app", 24, 60);
        service.sendBestEffort(user);
        verify(mail, never()).send(any(SimpleMailMessage.class));
        assertNotNull(user);
    }
}
