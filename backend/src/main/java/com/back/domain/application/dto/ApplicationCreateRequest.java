package com.back.domain.application.dto;

import jakarta.validation.constraints.NotNull;

public record ApplicationCreateRequest(
        @NotNull(message = "담을 공고를 골라 주세요.") Long postingId) {}
