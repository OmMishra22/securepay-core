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
}
