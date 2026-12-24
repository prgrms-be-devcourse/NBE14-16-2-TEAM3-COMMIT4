package com.back.domain.notification.dto;

import com.back.domain.notification.entity.Notification;
import com.back.domain.notification.entity.NotificationType;
import java.time.OffsetDateTime;
import java.time.ZoneId;

/**
 * 알림 하나.
 *
 * @param applicationId 누르면 갈 지원. 추천 알림이면 null
 * @param recommendCount 새 추천 공고 수. 추천 알림이 아니면 null
 */
public record NotificationResponse(
        Long id,
        NotificationType type,
        String title,
        String body,
        Long applicationId,
        Integer recommendCount,
        boolean read,
        OffsetDateTime createdAt) {

    public static NotificationResponse of(Notification notification) {
        return new NotificationResponse(
                notification.getId(),
                notification.getType(),
                notification.getTitle(),
                notification.getBody(),
                notification.getApplicationId(),
                notification.getRecommendCount(),
                notification.getReadAt() != null,
                notification.getCreatedAt().atZone(ZoneId.systemDefault()).toOffsetDateTime());
    }
}
