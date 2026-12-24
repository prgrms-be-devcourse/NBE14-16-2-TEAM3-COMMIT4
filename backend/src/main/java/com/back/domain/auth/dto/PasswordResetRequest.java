package com.back.domain.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 비밀번호 재설정 메일 보내기 요청 (명세 1-8). */
public record PasswordResetRequest(
        @NotBlank(message = "이메일을 입력해 주세요.")
        @Email(message = "이메일 형식이 아니에요.")
        @Size(max = 255, message = "이메일은 255자까지 쓸 수 있어요.")
        String email) {}
