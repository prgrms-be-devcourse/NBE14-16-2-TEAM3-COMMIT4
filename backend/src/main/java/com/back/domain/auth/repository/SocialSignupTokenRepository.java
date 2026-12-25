package com.back.domain.auth.repository;

import com.back.domain.user.entity.SocialProvider;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/**
 * 소셜 가입을 마칠 때까지 소셜 쪽에서 받은 정보를 Redis 에 둔다.
 *
 * <p>{@code auth:social-signup:{토큰 해시}} → {@link PendingSignup} JSON. 토큰 원문은 저장하지 않는다.
 */
@Repository
@RequiredArgsConstructor
public class SocialSignupTokenRepository {

    private static final String KEY_PREFIX = "auth:social-signup:";

    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper;

    /** 가입을 기다리는 소셜 사용자. 프론트가 바꿀 수 없게 서버가 들고 있는다. */
    public record PendingSignup(SocialProvider provider, String providerUserId, String email, boolean emailVerified) {}

    public void save(String token, PendingSignup pending, Duration ttl) {
        redis.opsForValue().set(key(token), jsonMapper.writeValueAsString(pending), ttl);
    }

    public Optional<PendingSignup> find(String token) {
        return Optional.ofNullable(redis.opsForValue().get(key(token)))
                .map(json -> jsonMapper.readValue(json, PendingSignup.class));
    }

    public void delete(String token) {
        redis.delete(key(token));
    }

    private static String key(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return KEY_PREFIX + HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 을 쓸 수 없습니다.", e);
        }
    }
}
