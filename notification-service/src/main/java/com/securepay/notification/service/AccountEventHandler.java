package com.securepay.notification.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.securepay.notification.model.AccountEvent;
import com.securepay.notification.model.NotificationEvent;
import com.securepay.notification.model.ProcessedEvent;
import com.securepay.notification.model.StaffAlert;
import com.securepay.notification.repository.NotificationRepository;
import com.securepay.notification.repository.StaffAlertRepository;
import com.securepay.notification.repository.ProcessedEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns account events (funding requests and decisions, security changes) into notifications. Same guarantees as the payment handler:
 * idempotent by event id, recorded in the same transaction as the notification, malformed input is not retried.
 */
@Service
public class AccountEventHandler {
    private static final Logger log = LoggerFactory.getLogger(AccountEventHandler.class);

    private final ProcessedEventRepository processed;
    private final NotificationRepository notifications;
    private final StaffAlertRepository staffAlerts;
    private final ObjectMapper json;
    private final boolean emailEnabled;

    public AccountEventHandler(ProcessedEventRepository processed, NotificationRepository notifications, StaffAlertRepository staffAlerts, ObjectMapper json,
                               @Value("${notification.email.enabled:false}") boolean emailEnabled) {
        this.processed = processed;
        this.notifications = notifications;
        this.staffAlerts = staffAlerts;
        this.json = json;
        this.emailEnabled = emailEnabled;
    }

    /** @return true if applied, false for a duplicate or a type with no notification. */
    @Transactional
    public boolean handle(String payload) {
        AccountEvent e = parse(payload);
        if (processed.existsById(e.eventId())) {
            log.info("Skipping duplicate event {}", e.eventId());
            return false;
        }
        processed.save(new ProcessedEvent(e.eventId(), e.type()));
        String message = switch (e.type()) {
            case "FUNDING_REQUESTED" -> "Your request to add " + e.amount() + " to your account was received and is waiting for approval.";
            case "FUNDING_CREDITED" -> e.amount() + " was added to your account.";
            case "FUNDING_REJECTED" -> "Your request to add " + e.amount() + " was not approved"
                    + (e.note() == null || e.note().isBlank() ? "." : ". Reason: " + e.note());
            case "SECURITY_PASSWORD_CHANGED" -> "Your password was changed. If this was not you, contact support straight away.";
            case "SECURITY_PASSWORD_RESET" -> "An administrator reset your password. You will be asked to choose a new one the next time you sign in.";
            case "SECURITY_ACCOUNT_DEACTIVATED" -> "Your account was deactivated. Contact support if you did not expect this.";
            case "SECURITY_ACCOUNT_ACTIVATED" -> "Your account was reactivated. You can sign in again.";
            default -> null;
        };
        if (message == null) {
            log.warn("No notification defined for event type {} (event {})", e.type(), e.eventId());
            return false;
        }
        NotificationEvent n = new NotificationEvent(e.userId(), message, e.eventId(), e.type(), null);
        if (emailEnabled) n.requestEmail();
        notifications.save(n);
        if (emailEnabled && "FUNDING_REQUESTED".equals(e.type()) && e.requestId() != null) {
            staffAlerts.save(new StaffAlert(e.eventId(), e.type(), e.requestId(), e.amount(), numeric(e.actorId())));
        }
        return true;
    }

    private static Long numeric(String id) {
        try {
            return id == null ? null : Long.valueOf(id);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private AccountEvent parse(String payload) {
        try {
            AccountEvent e = json.readValue(payload, AccountEvent.class);
            if (e.eventId() == null || e.eventId().isBlank() || e.type() == null || e.userId() == null) {
                throw new IllegalArgumentException("Event is missing eventId, type or userId");
            }
            if (e.type().startsWith("FUNDING_") && e.amount() == null) {
                throw new IllegalArgumentException("Funding event is missing the amount");
            }
            return e;
        } catch (JsonProcessingException ex) {
            throw new IllegalArgumentException("Unreadable account event", ex);
        }
    }
}
