package com.back.domain.auth.dto;

import static com.back.domain.auth.dto.SignupRequest.PASSWORD_MAX_BYTES;
import static com.back.domain.auth.dto.SignupRequest.PASSWORD_MAX_LENGTH;
import static com.back.domain.auth.dto.SignupRequest.PASSWORD_RULE;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 새 비밀번호 정하기 요청 (명세 1-9). 비밀번호 규칙은 가입(1-2)과 같다.
 *
 * <p>새 비밀번호와 확인이 같은지, 토큰이 맞는지는 명세의 고유 에러 코드({@code PASSWORD_MISMATCH}, {@code
 * INVALID_RESET_TOKEN})로 알려야 해서 서비스에서 본다. 토큰이 비어 있어도 {@code INVALID_RESET_TOKEN} 이다.
 */
public record PasswordResetConfirmRequest(
        String token,

        @NotBlank(message = "새 비밀번호를 입력해 주세요.")
        @Size(max = PASSWORD_MAX_LENGTH, message = "비밀번호는 64자까지 쓸 수 있어요.")
        @MaxUtf8Bytes(value = PASSWORD_MAX_BYTES, message = "비밀번호가 너무 길어요. 한글은 24자까지 쓸 수 있어요.")
        @Pattern(regexp = PASSWORD_RULE, message = "비밀번호는 8자 이상이고 대문자, 소문자, 숫자, 특수문자가 모두 들어가야 해요.")
        String newPassword,

        @NotBlank(message = "새 비밀번호 확인을 입력해 주세요.") String newPasswordConfirm) {}
