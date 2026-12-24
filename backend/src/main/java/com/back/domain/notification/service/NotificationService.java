package com.back.domain.notification.service;

import com.back.domain.notification.dto.NotificationListResponse;
import com.back.domain.notification.dto.NotificationResponse;
import com.back.domain.notification.entity.Notification;
import com.back.domain.notification.entity.NotificationSetting;
import com.back.domain.notification.event.NotificationEvent;
import com.back.domain.notification.repository.NotificationRepository;
import com.back.domain.notification.repository.NotificationSettingRepository;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationService {

    private final NotificationRepository notificationRepository;
    private final NotificationSettingRepository notificationSettingRepository;

    /**
     * 받기로 한 회원이면 알림을 저장한다. 설정은 가입할 때 만들므로, 없으면 저장하지 않고 경고를 남긴다.
     *
     * <p>부른 쪽에 트랜잭션이 있으면 거기에 들어간다. 부른 쪽의 기록과 알림이 함께 저장되거나 함께 취소된다.
     */
    @Transactional
    public void save(NotificationEvent event) {
        Optional<NotificationSetting> setting = notificationSettingRepository.findById(event.userId());
        if (setting.isEmpty()) {
            log.warn(
                    "알림 설정이 없는 회원이라 알림을 저장하지 않았습니다. type={}, userId={}",
                    event.getClass().getSimpleName(),
                    event.userId());
            return;
        }
        if (wants(setting.get(), event)) {
            notificationRepository.save(Notification.from(event));
        }
    }

    /** 최신 순. cursor 가 없으면 처음부터, 있으면 그 알림보다 오래된 것부터 준다. */
    @Transactional(readOnly = true)
    public NotificationListResponse getList(long userId, Long cursor, int size) {
        // 하나 더 읽어서 다음 쪽이 있는지 본다
        Limit limit = Limit.of(size + 1);
        List<Notification> rows = cursor == null
                ? notificationRepository.findByUserIdOrderByIdDesc(userId, limit)
                : notificationRepository.findByUserIdAndIdLessThanOrderByIdDesc(userId, cursor, limit);
        boolean hasNext = rows.size() > size;
        List<Notification> page = hasNext ? rows.subList(0, size) : rows;
        String nextCursor = hasNext ? page.getLast().getId().toString() : null;
        return new NotificationListResponse(
                page.stream().map(NotificationResponse::of).toList(), countUnread(userId), nextCursor, hasNext);
    }

    @Transactional(readOnly = true)
    public long countUnread(long userId) {
        return notificationRepository.countByUserIdAndReadAtIsNull(userId);
    }

    /** 이미 읽은 알림이어도 성공이다. 없거나 남의 알림이면 404. */
    @Transactional
    public void read(long userId, long notificationId) {
        if (!notificationRepository.existsByIdAndUserId(notificationId, userId)) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        notificationRepository.markRead(notificationId, userId, now());
    }

    @Transactional
    public void readAll(long userId) {
        notificationRepository.markAllRead(userId, now());
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneId.systemDefault());
    }

    private static boolean wants(NotificationSetting setting, NotificationEvent event) {
        if (!setting.isWebEnabled()) {
            return false;
        }
        return !(event instanceof NotificationEvent.PostingsRecommended) || setting.isRecommendEnabled();
    }
}
