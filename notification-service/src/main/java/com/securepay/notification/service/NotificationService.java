package com.securepay.notification.service;

import com.securepay.notification.model.NotificationEvent;
import com.securepay.notification.repository.NotificationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class NotificationService {
    private final NotificationRepository repository;

    public NotificationService(NotificationRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public List<NotificationEvent> getNotifications(Long userId) {
        return repository.findTop100ByUserIdOrderByCreatedAtDescIdDesc(userId);
    }

    @Transactional(readOnly = true)
    public long unreadCount(Long userId) {
        return repository.countByUserIdAndReadAtIsNull(userId);
    }

    public int markAllRead(Long userId) {
        return repository.markAllRead(userId, java.time.Instant.now());
    }

    /** @return true if this call changed it; false if it was already read or is not this user's. */
    public boolean markRead(Long userId, Long id) {
        return repository.markRead(id, userId, java.time.Instant.now()) == 1;
    }
}
