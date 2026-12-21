package com.securepay.notification.service;

import com.securepay.notification.model.NotificationEvent;
import com.securepay.notification.repository.NotificationRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends the emails for notifications that were queued PENDING. It runs apart from event processing, so a slow or
 * broken mail server never holds up Kafka. Delivery is at-least-once: if the process dies between sending and
 * recording SENT, that one email can be sent twice; it is never silently dropped. Failures retry with exponential
 * backoff and end as FAILED after the configured attempts. Mail content is the notification text only: no balances,
 * no account numbers. Addresses are never logged.
 */
@Component
@ConditionalOnProperty(name = "notification.email.enabled", havingValue = "true")
public class EmailDispatcher {
    private static final Logger log = LoggerFactory.getLogger(EmailDispatcher.class);

    private final NotificationRepository notifications;
    private final ContactClient contacts;
    private final JavaMailSender mail;
    private final String from;
    private final String appUrl;
    private final int maxAttempts;
    private final long baseDelaySeconds;

    public EmailDispatcher(NotificationRepository notifications, ContactClient contacts, JavaMailSender mail,
                           @Value("${notification.email.from:noreply@securepay.local}") String from,
                           @Value("${notification.email.app-url:http://localhost:3000}") String appUrl,
                           @Value("${notification.email.max-attempts:8}") int maxAttempts,
                           @Value("${notification.email.base-delay-seconds:30}") long baseDelaySeconds) {
        this.notifications = notifications;
        this.contacts = contacts;
        this.mail = mail;
        this.from = from;
        this.appUrl = appUrl;
        this.maxAttempts = maxAttempts;
        this.baseDelaySeconds = baseDelaySeconds;
    }

    @Scheduled(fixedDelayString = "${notification.email.poll-interval-ms:5000}")
    public void dispatchDue() {
        List<NotificationEvent> due = notifications
                .findTop20ByEmailStatusAndEmailNextAttemptAtLessThanEqualOrderByIdAsc("PENDING", Instant.now());
        for (NotificationEvent n : due) {
            deliver(n);
        }
    }

    void deliver(NotificationEvent n) {
        try {
            Optional<ContactClient.Contact> contact = contacts.find(n.getUserId());
            if (contact.isEmpty() || contact.get().email() == null || contact.get().email().isBlank()) {
                n.emailSkipped("no verified email address");
            } else {
                SimpleMailMessage m = new SimpleMailMessage();
                m.setFrom(from);
                m.setTo(contact.get().email());
                m.setSubject(subject(n));
                m.setText("Hello " + (contact.get().name() == null ? "" : contact.get().name()) + ",\n\n" + n.getMessage()
                        + "\n\nSign in to see the details: " + appUrl + "\n\nSecurePay");
                mail.send(m);
                n.emailSent(Instant.now());
            }
        } catch (RuntimeException e) {
            long delay = Math.min(baseDelaySeconds * (1L << Math.min(n.getEmailAttempts(), 10)), 3600);
            n.emailFailedAttempt(Instant.now().plus(Duration.ofSeconds(delay)), maxAttempts, e.getClass().getSimpleName());
            log.warn("Email for notification {} not sent (attempt {}, status {}): {}", n.getId(), n.getEmailAttempts(), n.getEmailStatus(), describe(e));
        }
        notifications.save(n);
    }

    private static String subject(NotificationEvent n) {
        return switch (n.getType() == null ? "" : n.getType()) {
            case "PAYMENT_COMPLETED" -> "SecurePay: payment completed";
            case "PAYMENT_FAILED" -> "SecurePay: payment not completed";
            case "PAYMENT_REVERSED" -> "SecurePay: payment reversed";
            case "PAYMENT_NEEDS_REVIEW" -> "SecurePay: payment under review";
            case "FUNDING_REQUESTED" -> "SecurePay: money request received";
            case "FUNDING_CREDITED" -> "SecurePay: money added to your account";
            case "FUNDING_REJECTED" -> "SecurePay: money request not approved";
            case "SECURITY_PASSWORD_CHANGED" -> "SecurePay: your password was changed";
            case "SECURITY_PASSWORD_RESET" -> "SecurePay: your password was reset";
            case "SECURITY_ACCOUNT_DEACTIVATED" -> "SecurePay: your account was deactivated";
            case "SECURITY_ACCOUNT_ACTIVATED" -> "SecurePay: your account was reactivated";
            default -> "SecurePay: account update";
        };
    }

    private static final java.util.regex.Pattern ADDRESS = java.util.regex.Pattern.compile("[\\w.+%-]+@[\\w.-]+");

    /** The failure chain (class and provider reply) with e-mail addresses removed, so the log says why without exposing who. */
    static String describe(Throwable e) {
        StringBuilder out = new StringBuilder();
        int depth = 0;
        for (Throwable t = e; t != null && depth < 4; t = t.getCause(), depth++) {
            if (depth > 0) {
                out.append(" <- ");
            }
            out.append(t.getClass().getSimpleName());
            if (t.getMessage() != null) {
                String m = ADDRESS.matcher(t.getMessage()).replaceAll("<address>").replaceAll("\\s+", " ");
                out.append(": ").append(m, 0, Math.min(m.length(), 200));
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return out.toString();
    }
}
