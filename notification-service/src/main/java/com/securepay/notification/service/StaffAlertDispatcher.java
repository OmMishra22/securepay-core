package com.securepay.notification.service;

import com.securepay.notification.model.StaffAlert;
import com.securepay.notification.repository.StaffAlertRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Sends "a request is waiting for you" to everyone who can decide it, as ONE message with the approvers in Bcc (so
 * nobody sees anyone else's address and a failure cannot leave half of them told). Same delivery rules as
 * {@link EmailDispatcher}: separate from the Kafka handler, exponential backoff, at-least-once. Contains the amount
 * and a link, no balances or account numbers. Addresses are never logged.
 */
@Component
@ConditionalOnProperty(name = "notification.email.enabled", havingValue = "true")
public class StaffAlertDispatcher {
    private static final Logger log = LoggerFactory.getLogger(StaffAlertDispatcher.class);

    private final StaffAlertRepository alerts;
    private final ApproversClient approvers;
    private final JavaMailSender mail;
    private final String from;
    private final String appUrl;
    private final int maxAttempts;
    private final long baseDelaySeconds;

    public StaffAlertDispatcher(StaffAlertRepository alerts, ApproversClient approvers, JavaMailSender mail,
                                @Value("${notification.email.from:noreply@securepay.local}") String from,
                                @Value("${notification.email.app-url:http://localhost:3000}") String appUrl,
                                @Value("${notification.email.max-attempts:8}") int maxAttempts,
                                @Value("${notification.email.base-delay-seconds:30}") long baseDelaySeconds) {
        this.alerts = alerts;
        this.approvers = approvers;
        this.mail = mail;
        this.from = from;
        this.appUrl = appUrl;
        this.maxAttempts = maxAttempts;
        this.baseDelaySeconds = baseDelaySeconds;
    }

    @Scheduled(fixedDelayString = "${notification.email.poll-interval-ms:5000}")
    public void dispatchDue() {
        for (StaffAlert a : alerts.findTop20ByStatusAndNextAttemptAtLessThanEqualOrderByIdAsc("PENDING", Instant.now())) {
            deliver(a);
        }
    }

    void deliver(StaffAlert a) {
        try {
            List<String> to = approvers.find("FUNDING_APPROVE", a.getExcludeUserId());
            if (to.isEmpty()) {
                a.skipped("no approver with a confirmed email address");
            } else {
                SimpleMailMessage m = new SimpleMailMessage();
                m.setFrom(from);
                m.setTo(from);
                m.setBcc(to.toArray(new String[0]));
                m.setSubject("SecurePay: a money request is waiting for approval");
                m.setText("A request to add " + a.getAmount() + " to a customer account is waiting for approval.\n\n"
                        + "Review it here: " + appUrl + "/ops/funding?open=" + a.getRequestId() + "&status=PENDING"
                        + "\n\nYou are receiving this because you can approve money requests. A request you made yourself "
                        + "must be decided by someone else.\n\nSecurePay");
                mail.send(m);
                a.sent(Instant.now());
            }
        } catch (RuntimeException e) {
            long delay = Math.min(baseDelaySeconds * (1L << Math.min(a.getAttempts(), 10)), 3600);
            a.failedAttempt(Instant.now().plus(Duration.ofSeconds(delay)), maxAttempts, EmailDispatcher.describe(e));
            log.warn("Staff alert {} not sent (attempt {}, status {}): {}", a.getId(), a.getAttempts(), a.getStatus(), EmailDispatcher.describe(e));
        }
        alerts.save(a);
    }
}
