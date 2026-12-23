package com.back.domain.auth.repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

/**
 * Refresh 토큰을 Redis 에 둔다 (명세 '정할 것' 4, 2026-12-23 Redis 로 정함).
 *
 * <p>토큰 원문은 저장하지 않고 SHA-256 값만 저장한다. Redis 가 새어도 그 값으로는 로그인할 수 없다.
 *
 * <ul>
 *   <li>{@code auth:refresh:{토큰 해시}} → 사용자 ID. 유효 시간이 지나면 Redis 가 지운다.
 *   <li>{@code auth:refresh-user:{사용자 ID}} → 그 사용자의 토큰 해시 모음. 비밀번호를 바꾸거나 탈퇴할 때 한꺼번에 지우려고 둔다.
 * </ul>
 */
@Repository
@RequiredArgsConstructor
public class RefreshTokenRepository {

    private static final String TOKEN_KEY_PREFIX = "auth:refresh:";
    private static final String USER_KEY_PREFIX = "auth:refresh-user:";

    private final StringRedisTemplate redis;

    public void save(String token, long userId, Duration ttl) {
        String hash = hash(token);
        String userKey = USER_KEY_PREFIX + userId;
        redis.opsForValue().set(TOKEN_KEY_PREFIX + hash, Long.toString(userId), ttl);
        redis.opsForSet().add(userKey, hash);
        // 모음은 가장 늦게 만든 토큰만큼 남긴다. 그 안의 지난 해시는 가리키는 키가 이미 없어 해가 없다.
        redis.expire(userKey, ttl);
    }

    /** 토큰을 꺼내면서 지운다. 같은 토큰은 한 번만 쓸 수 있다. 없거나 만료됐으면 빈 값. */
    public Optional<Long> consume(String token) {
        String hash = hash(token);
        String userId = redis.opsForValue().getAndDelete(TOKEN_KEY_PREFIX + hash);
        if (userId == null) {
            return Optional.empty();
        }
        redis.opsForSet().remove(USER_KEY_PREFIX + userId, hash);
        return Optional.of(Long.parseLong(userId));
    }

    /** 그 사용자의 Refresh 토큰을 모두 지운다. 모든 기기에서 로그아웃된다. */
    public void deleteAllByUserId(long userId) {
        String userKey = USER_KEY_PREFIX + userId;
        Set<String> hashes = redis.opsForSet().members(userKey);
        if (hashes != null && !hashes.isEmpty()) {
            redis.delete(hashes.stream().map(hash -> TOKEN_KEY_PREFIX + hash).toList());
        }
        redis.delete(userKey);
    }

    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 을 쓸 수 없습니다.", e);
        }
    }
}
