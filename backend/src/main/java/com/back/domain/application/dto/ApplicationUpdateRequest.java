package com.back.domain.application.dto;

import jakarta.validation.constraints.NotNull;

public record ApplicationUpdateRequest(
        @NotNull(message = "마감 알림을 켤지 골라 주세요.") Boolean deadlineAlertOn) {}
