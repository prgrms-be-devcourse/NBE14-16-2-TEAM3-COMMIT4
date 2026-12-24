package com.back.domain.notification.repository;

import com.back.domain.notification.entity.NotificationSetting;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface NotificationSettingRepository extends JpaRepository<NotificationSetting, Long> {

    /** 트랜잭션의 첫 조회여야 한다. 다른 조회를 먼저 하면 MySQL 이 잠그기 전의 옛 값을 보여 줄 수 있다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from NotificationSetting s where s.userId = :userId")
    Optional<NotificationSetting> findByUserIdForUpdate(long userId);
}
