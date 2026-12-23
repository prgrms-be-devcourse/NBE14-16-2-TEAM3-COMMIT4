package com.back.global.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Date;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class JwtProviderTest {

    private static final String SECRET = "unit-test-jwt-secret-0123456789abcdef";
    private static final Instant NOW = Instant.parse("2026-12-22T00:00:00Z");

    private final JwtProperties properties = new JwtProperties(SECRET, Duration.ofMinutes(30));
    private final JwtProvider provider = providerAt(NOW);

    private JwtProvider providerAt(Instant instant) {
        return new JwtProvider(properties, Clock.fixed(instant, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("만든 토큰에서 사용자 ID를 다시 꺼낸다")
    void roundTrip() {
        String token = provider.createAccessToken(42L);

        assertThat(provider.parseAccessToken(token)).isEqualTo(42L);
    }

    @Test
    @DisplayName("30분이 지난 토큰은 TOKEN_EXPIRED")
    void expired() {
        String token = provider.createAccessToken(42L);
        JwtProvider later = providerAt(NOW.plus(Duration.ofMinutes(31)));

        assertThatThrownBy(() -> later.parseAccessToken(token))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.TOKEN_EXPIRED));
    }

    @Test
    @DisplayName("다른 키로 서명한 토큰은 INVALID_TOKEN")
    void wrongKey() {
        JwtProvider other =
                new JwtProvider(new JwtProperties("another-secret-0123456789abcdefghijkl", Duration.ofMinutes(30)));
        String token = other.createAccessToken(42L);

        assertInvalid(token);
    }

    @Test
    @DisplayName("모양이 틀린 토큰은 INVALID_TOKEN")
    void malformed() {
        assertInvalid("not-a-jwt");
        assertInvalid("");
    }

    @Test
    @DisplayName("Access 토큰 표시가 없는 토큰은 INVALID_TOKEN")
    void notAccessToken() {
        String token = Jwts.builder()
                .subject("42")
                .claim("type", "refresh")
                .expiration(Date.from(NOW.plus(Duration.ofMinutes(10))))
                .signWith(Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8)))
                .compact();

        assertInvalid(token);
    }

    @Test
    @DisplayName("서명 키가 32바이트보다 짧으면 앱이 뜨지 않는다")
    void shortSecret() {
        assertThatThrownBy(() -> new JwtProperties("too-short", Duration.ofMinutes(30)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private void assertInvalid(String token) {
        assertThatThrownBy(() -> provider.parseAccessToken(token))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.INVALID_TOKEN));
    }
}
