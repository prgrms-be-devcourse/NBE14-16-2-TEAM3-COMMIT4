package com.back.domain.notification.event;

import com.back.domain.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 다른 도메인이 내보낸 이벤트를 받아 알림으로 저장한다. */
@Component
@RequiredArgsConstructor
public class NotificationEventListener {

    private final NotificationService notificationService;

    /** 내보낸 쪽의 트랜잭션 안에서 바로 저장한다. 예외를 잡지 않아야 저장에 실패했을 때 내보낸 쪽의 일도 함께 취소된다. */
    @EventListener
    public void on(NotificationEvent event) {
        notificationService.save(event);
    }
}
