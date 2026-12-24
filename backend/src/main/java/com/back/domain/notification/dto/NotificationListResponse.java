package com.back.domain.notification.dto;

import java.util.List;

/**
 * 알림 목록. 최신 순이다.
 *
 * @param unreadCount 이 쪽이 아니라 내 알림 전체에서 안 읽은 수
 */
public record NotificationListResponse(
        List<NotificationResponse> items, long unreadCount, String nextCursor, boolean hasNext) {}
