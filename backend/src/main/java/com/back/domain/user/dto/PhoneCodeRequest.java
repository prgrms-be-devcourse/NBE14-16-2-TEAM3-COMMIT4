package com.back.domain.user.dto;

import jakarta.validation.constraints.NotBlank;

/** 휴대폰 코드 보내기 요청 (명세 0-A). 번호 형식은 서비스에서 보고 INVALID_PHONE_NUMBER 로 알린다. */
public record PhoneCodeRequest(
        @NotBlank(message = "휴대폰 번호를 입력해 주세요.") String phoneNumber) {}
