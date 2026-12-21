package com.securepay.notification.repository;

import com.securepay.notification.model.NotificationEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface NotificationRepository extends JpaRepository<NotificationEvent, Long> {
    List<NotificationEvent> findTop100ByUserIdOrderByCreatedAtDescIdDesc(Long userId);

    long countByEventId(String eventId);

    long countByUserIdAndReadAtIsNull(Long userId);

    /** Only unread rows of this user are touched, so a repeat is a harmless no-op and nobody can mark another user's rows. */
    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true, flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("update NotificationEvent n set n.readAt = :now where n.userId = :userId and n.readAt is null")
    int markAllRead(@org.springframework.data.repository.query.Param("userId") Long userId, @org.springframework.data.repository.query.Param("now") java.time.Instant now);

    @org.springframework.transaction.annotation.Transactional
    @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true, flushAutomatically = true)
    @org.springframework.data.jpa.repository.Query("update NotificationEvent n set n.readAt = :now where n.id = :id and n.userId = :userId and n.readAt is null")
    int markRead(@org.springframework.data.repository.query.Param("id") Long id, @org.springframework.data.repository.query.Param("userId") Long userId, @org.springframework.data.repository.query.Param("now") java.time.Instant now);

    List<NotificationEvent> findTop20ByEmailStatusAndEmailNextAttemptAtLessThanEqualOrderByIdAsc(String emailStatus, java.time.Instant now);
}
