package com.securepay.notification.controller;

import com.securepay.notification.service.NotificationService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;

/** Read-only: notifications are created exclusively by the Kafka consumer. */
@RestController
@RequestMapping("/notifications")
public class NotificationController {
    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    public record NotificationView(Long id, String type, Long transactionId, String message, Instant createdAt, boolean read) {
    }

    @GetMapping("/{userId}")
    @PreAuthorize("hasAuthority('NOTIFICATION_READ_OWN') and @ownership.owns(authentication, #userId)")
    public ResponseEntity<List<NotificationView>> getForUser(@PathVariable Long userId) {
        return ResponseEntity.ok(notificationService.getNotifications(userId).stream()
                .map(n -> new NotificationView(n.getId(), n.getType(), n.getTransactionId(), n.getMessage(), n.getCreatedAt(), n.getReadAt() != null))
                .toList());
    }

    public record Unread(long count) {
    }

    public record Marked(int marked) {
    }

    @GetMapping("/{userId}/unread-count")
    @PreAuthorize("hasAuthority('NOTIFICATION_READ_OWN') and @ownership.owns(authentication, #userId)")
    public Unread unread(@PathVariable Long userId) {
        return new Unread(notificationService.unreadCount(userId));
    }

    @PostMapping("/{userId}/read-all")
    @PreAuthorize("hasAuthority('NOTIFICATION_READ_OWN') and @ownership.owns(authentication, #userId)")
    public Marked readAll(@PathVariable Long userId) {
        return new Marked(notificationService.markAllRead(userId));
    }

    @PostMapping("/{userId}/{id}/read")
    @PreAuthorize("hasAuthority('NOTIFICATION_READ_OWN') and @ownership.owns(authentication, #userId)")
    public Marked readOne(@PathVariable Long userId, @PathVariable Long id) {
        return new Marked(notificationService.markRead(userId, id) ? 1 : 0);
    }
}
