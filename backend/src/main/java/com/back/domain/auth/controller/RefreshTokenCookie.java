package com.back.domain.auth.controller;

import com.back.domain.auth.config.RefreshTokenProperties;
import java.time.Duration;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * Refresh 토큰 쿠키를 만든다. 명세 0-1: {@code HttpOnly; Secure; SameSite=Lax}.
 *
 * <p>경로를 {@code /api/v1/auth}로 좁혀서 토큰 다시 받기와 로그아웃 요청에만 붙어 가게 한다.
 */
@Component
@RequiredArgsConstructor
public class RefreshTokenCookie {

    public static final String NAME = "refresh_token";
    private static final String PATH = "/api/v1/auth";

    private final RefreshTokenProperties properties;

    /** 새 Refresh 토큰을 담은 쿠키. */
    public ResponseCookie issue(String refreshToken) {
        return base(refreshToken).maxAge(properties.ttl()).build();
    }

    /** 브라우저에서 쿠키를 지우게 하는 쿠키. */
    public ResponseCookie expire() {
        return base("").maxAge(Duration.ZERO).build();
    }

    private ResponseCookie.ResponseCookieBuilder base(String value) {
        return ResponseCookie.from(NAME, value)
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite("Lax")
                .path(PATH);
    }
}
