package com.back.domain.application.dto;

import com.back.domain.application.entity.ApplicationStatus;
import jakarta.validation.constraints.NotNull;

public record ApplicationStatusUpdateRequest(
        @NotNull(message = "바꿀 상태를 골라 주세요.") ApplicationStatus status, Boolean confirmNoDocuments) {}
