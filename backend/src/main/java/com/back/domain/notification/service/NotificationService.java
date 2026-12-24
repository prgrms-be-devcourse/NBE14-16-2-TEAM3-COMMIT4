package com.back.domain.notification.service;

import com.back.domain.notification.entity.Notification;
import com.back.domain.notification.entity.NotificationSetting;
import com.back.domain.notification.event.NotificationEvent;
import com.back.domain.notification.repository.NotificationRepository;
import com.back.domain.notification.repository.NotificationSettingRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final NotificationSettingRepository notificationSettingRepository;

    /**
     * 받기로 한 회원이면 알림을 저장한다. 설정이 없는 회원은 저장하지 않는다. 설정은 가입할 때 만든다.
     *
     * <p>부른 쪽에 트랜잭션이 있으면 거기에 들어간다. 부른 쪽의 기록과 알림이 함께 저장되거나 함께 취소된다.
     */
    @Transactional
    public void save(NotificationEvent event) {
        boolean wanted = notificationSettingRepository
                .findById(event.userId())
                .filter(setting -> wants(setting, event))
                .isPresent();
        if (wanted) {
            notificationRepository.save(Notification.from(event));
        }
    }

    private static boolean wants(NotificationSetting setting, NotificationEvent event) {
        if (!setting.isWebEnabled()) {
            return false;
        }
        return !(event instanceof NotificationEvent.PostingsRecommended) || setting.isRecommendEnabled();
    }
}
