package com.back.domain.notification.dto;

import jakarta.validation.constraints.NotNull;
import java.util.List;

/** 알림 설정 저장. 바꾸지 않은 칸까지 모두 보낸다. 시점이 빈 배열이면 그 알림을 받지 않는다. */
public record NotificationSettingRequest(
        @NotNull(message = "웹 알림을 켤지 골라 주세요.") Boolean webEnabled,
        @NotNull(message = "추천 공고 알림을 켤지 골라 주세요.") Boolean recommendEnabled,
        @NotNull(message = "일정 알림 시점을 보내 주세요.") @AlertDays List<Integer> scheduleAlertDays,
        @NotNull(message = "마감 알림 시점을 보내 주세요.") @AlertDays List<Integer> deadlineAlertDays) {}
