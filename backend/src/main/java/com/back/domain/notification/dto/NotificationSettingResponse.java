package com.back.domain.notification.dto;

import com.back.domain.notification.entity.NotificationSetting;
import java.util.Collection;
import java.util.List;

/** 저장된 알림 설정. 시점은 작은 수부터 놓는다. */
public record NotificationSettingResponse(
        boolean webEnabled,
        boolean recommendEnabled,
        List<Integer> scheduleAlertDays,
        List<Integer> deadlineAlertDays) {

    public static NotificationSettingResponse of(
            NotificationSetting setting, Collection<Integer> scheduleAlertDays, Collection<Integer> deadlineAlertDays) {
        return new NotificationSettingResponse(
                setting.isWebEnabled(),
                setting.isRecommendEnabled(),
                scheduleAlertDays.stream().sorted().toList(),
                deadlineAlertDays.stream().sorted().toList());
    }
}
