package com.back.domain.auth.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Refresh 토큰 설정. {@code app.auth.refresh-token} 아래 값을 읽는다.
 *
 * @param ttl 유효 시간. 명세 0-1 기준 14일. Redis 에도 이 시간만큼만 남는다.
 * @param cookieSecure 쿠키에 Secure 를 붙일지. 명세대로 기본은 켠다. 브라우저는 http://localhost 에서도 Secure 쿠키를 받는다.
 */
@ConfigurationProperties(prefix = "app.auth.refresh-token")
public record RefreshTokenProperties(Duration ttl, boolean cookieSecure) {

    public RefreshTokenProperties {
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new IllegalArgumentException("app.auth.refresh-token.ttl 은 0보다 커야 합니다.");
        }
    }
}
