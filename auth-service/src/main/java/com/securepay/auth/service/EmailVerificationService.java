package com.securepay.auth.service;

import com.securepay.auth.domain.AuthUser;
import com.securepay.auth.domain.EmailVerificationToken;
import com.securepay.auth.repository.AuthUserRepository;
import com.securepay.auth.repository.EmailVerificationTokenRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * Proves that a user controls the email address they gave. A 256-bit random link token is mailed to the address; only
 * its SHA-256 hash is stored, it is single-use and expires. Until it is redeemed the address is "unverified" and no
 * notification email is sent to it (see the internal contact lookup). Sending is best effort and the user can ask for
 * a new link; failures never break registration.
 */
@Service
public class EmailVerificationService {
    private static final Logger log = LoggerFactory.getLogger(EmailVerificationService.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final AuthUserRepository users;
    private final EmailVerificationTokenRepository tokens;
    private final JavaMailSender mail;
    private final AuditService audit;
    private final boolean enabled;
    private final String from;
    private final String appUrl;
    private final Duration validFor;
    private final Duration resendEvery;

    public EmailVerificationService(AuthUserRepository users, EmailVerificationTokenRepository tokens, JavaMailSender mail,
                                    AuditService audit,
                                    @Value("${auth.email.enabled:false}") boolean enabled,
                                    @Value("${auth.email.from:noreply@securepay.local}") String from,
                                    @Value("${auth.email.app-url:http://localhost:3000}") String appUrl,
                                    @Value("${auth.email.verification-hours:24}") long validHours,
                                    @Value("${auth.email.resend-seconds:60}") long resendSeconds) {
        this.users = users;
        this.tokens = tokens;
        this.mail = mail;
        this.audit = audit;
        this.enabled = enabled;
        this.from = from;
        this.appUrl = appUrl.endsWith("/") ? appUrl.substring(0, appUrl.length() - 1) : appUrl;
        this.validFor = Duration.ofHours(validHours);
        this.resendEvery = Duration.ofSeconds(resendSeconds);
    }

    /** Sends a fresh link, ignoring failures: used right after sign-up, where the user can always ask again. */
    public void sendBestEffort(AuthUser user) {
        try {
            send(user);
        } catch (RuntimeException e) {
            log.warn("Verification email for user {} not sent: {}", user.getId(), e.getClass().getSimpleName());
        }
    }

    /** User-requested resend. Throttled so the endpoint cannot be used to flood an inbox. */
    public void resend(Long userId) {
        AuthUser user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User not found"));
        if (user.isEmailVerified()) {
            throw ApiException.conflict("ALREADY_VERIFIED", "Your email address is already verified");
        }
        tokens.findFirstByUserIdOrderByIdDesc(userId).ifPresent(last -> {
            if (last.getCreatedAt().plus(resendEvery).isAfter(Instant.now())) {
                throw ApiException.tooManyRequests("RESEND_TOO_SOON", "A link was just sent. Wait a minute before asking for another.");
            }
        });
        if (!enabled) {
            throw ApiException.conflict("EMAIL_NOT_CONFIGURED", "This installation is not set up to send email");
        }
        send(user);
    }

    private void send(AuthUser user) {
        if (!enabled || user.isEmailVerified()) return;
        Instant now = Instant.now();
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        tokens.retireOpenTokens(user.getId(), now);
        tokens.save(new EmailVerificationToken(user.getId(), hash(token), now, now.plus(validFor)));
        SimpleMailMessage m = new SimpleMailMessage();
        m.setFrom(from);
        m.setTo(user.getEmail());
        m.setSubject("SecurePay: confirm your email address");
        m.setText("Hello " + user.getUsername() + ",\n\nConfirm that this is your email address so we can send you account "
                + "updates:\n\n" + appUrl + "/verify-email?token=" + token + "\n\nThe link works once and expires in "
                + validFor.toHours() + " hours. If you did not create a SecurePay account, ignore this message: nothing "
                + "will be sent to this address.\n\nSecurePay");
        mail.send(m);
    }

    /** Redeems a link. Every failure looks the same, so a guesser learns nothing. */
    public void verify(String token, String ip) {
        Instant now = Instant.now();
        EmailVerificationToken t = tokens.findByTokenHash(hash(token == null ? "" : token.trim())).orElse(null);
        if (t == null || !t.isUsable(now) || tokens.redeem(t.getId(), now) != 1) {
            throw ApiException.badRequest("INVALID_VERIFICATION_LINK", "This link is invalid or has expired. Request a new one from your account.");
        }
        AuthUser user = users.findById(t.getUserId()).orElseThrow(() -> ApiException.notFound("User not found"));
        user.markEmailVerified(now);
        users.save(user);
        audit.record(user.getUsername(), "EMAIL_VERIFIED", "user:" + user.getId(), "SUCCESS", null, ip);
    }

    static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
