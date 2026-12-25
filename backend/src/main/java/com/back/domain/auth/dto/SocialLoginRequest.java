package com.back.domain.auth.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 소셜 로그인 요청 (명세 1-6).
 *
 * @param redirectUri 프론트가 로그인 창을 열 때 쓴 주소
 * @param state 프론트가 로그인 창을 열 때 만든 값. 돌아온 값과 같은지는 프론트가 먼저 확인한다. 네이버는 토큰을 받을 때도 쓴다
 */
public record SocialLoginRequest(
        @NotBlank(message = "인가 코드가 필요해요.") String authorizationCode,
        @NotBlank(message = "돌아올 주소가 필요해요.") String redirectUri,
        String state) {}
