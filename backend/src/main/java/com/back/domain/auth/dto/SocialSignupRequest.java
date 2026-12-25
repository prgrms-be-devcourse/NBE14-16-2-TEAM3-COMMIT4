package com.back.domain.auth.dto;

import com.back.domain.user.entity.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 소셜 가입 마치기 요청 (명세 1-7). 닉네임 규칙은 이메일 가입과 같다.
 *
 * @param signupToken 소셜 로그인 응답으로 받은 토큰. 없으면 명세대로 401 을 주려고 여기서 보지 않는다
 * @param emailCode 가입 이메일 코드. 소셜 로그인 응답의 emailVerificationRequired 가 true 일 때만 필요하다
 */
public record SocialSignupRequest(
        String signupToken,

        String emailCode,

        @NotBlank(message = "닉네임을 입력해 주세요.")
        @Size(max = User.NICKNAME_MAX_LENGTH, message = "닉네임은 12자까지 쓸 수 있어요.")
        @Pattern(regexp = SignupRequest.NICKNAME_RULE, message = "닉네임에 공백이나 보이지 않는 글자를 쓸 수 없어요.")
        String nickname,

        @NotNull(message = "약관 동의 값이 필요해요.") @Valid SignupRequest.Agreements agreements) {}
