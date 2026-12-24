package com.back.domain.notification.repository;

import com.back.domain.notification.entity.NotificationTiming;
import com.back.domain.notification.entity.TimingKind;
import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface NotificationTimingRepository extends JpaRepository<NotificationTiming, NotificationTiming.Key> {

    List<NotificationTiming> findByUserId(long userId);

    /** 웹 알림을 켠 회원의 시점만 찾는다. */
    @Query("""
            select t from NotificationTiming t join NotificationSetting s on s.userId = t.userId
            where t.kind = :kind and t.userId in :userIds and s.webEnabled = true
            """)
    List<NotificationTiming> findOfWebEnabledUsers(TimingKind kind, Collection<Long> userIds);
}
