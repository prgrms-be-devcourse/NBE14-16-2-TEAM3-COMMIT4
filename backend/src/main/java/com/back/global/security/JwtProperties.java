package com.back.global.security;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 로그인 토큰(JWT) 설정. {@code app.jwt} 아래 값을 읽는다.
 *
 * @param secret 서명 키. HS256 이라 32바이트 이상이어야 한다. 배포 환경은 환경변수 {@code JWT_SECRET}.
 * @param accessTokenTtl Access 토큰 유효 시간. 명세 0-1 기준 30분.
 */
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(String secret, Duration accessTokenTtl) {

    private static final int MIN_SECRET_BYTES = 32;

    public JwtProperties {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
            throw new IllegalArgumentException("app.jwt.secret(JWT_SECRET)은 32바이트 이상이어야 합니다.");
        }
        if (accessTokenTtl == null || accessTokenTtl.isNegative() || accessTokenTtl.isZero()) {
            throw new IllegalArgumentException("app.jwt.access-token-ttl 은 0보다 커야 합니다.");
        }
    }
}
