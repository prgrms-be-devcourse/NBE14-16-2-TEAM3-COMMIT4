package com.back.domain.user.dto;

import jakarta.validation.constraints.NotBlank;

/** 휴대폰 인증 요청 (명세 0-B). */
public record PhoneVerifyRequest(
        @NotBlank(message = "휴대폰 번호를 입력해 주세요.") String phoneNumber,
        @NotBlank(message = "인증 코드를 입력해 주세요.") String code) {}
