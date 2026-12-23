package com.back.domain.notification.repository;

import com.back.domain.notification.entity.NotificationTiming;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NotificationTimingRepository extends JpaRepository<NotificationTiming, NotificationTiming.Key> {

    List<NotificationTiming> findByUserId(long userId);
}
