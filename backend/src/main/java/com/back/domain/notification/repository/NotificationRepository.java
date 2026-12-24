package com.back.domain.notification.repository;

import com.back.domain.notification.entity.Notification;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    List<Notification> findByUserIdOrderByIdDesc(long userId, Limit limit);

    List<Notification> findByUserIdAndIdLessThanOrderByIdDesc(long userId, long cursor, Limit limit);

    long countByUserIdAndReadAtIsNull(long userId);

    boolean existsByIdAndUserId(long id, long userId);

    /** 이미 읽은 알림이면 처음 읽은 시각을 그대로 둔다. */
    @Modifying
    @Query("update Notification n set n.readAt = :now where n.id = :id and n.userId = :userId and n.readAt is null")
    void markRead(long id, long userId, LocalDateTime now);

    @Modifying
    @Query("update Notification n set n.readAt = :now where n.userId = :userId and n.readAt is null")
    void markAllRead(long userId, LocalDateTime now);
}
