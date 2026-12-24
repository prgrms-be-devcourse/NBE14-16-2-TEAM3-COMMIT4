package com.back.domain.auth.repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * 비밀번호 재설정 토큰을 Redis 에 둔다 (명세 0장: 재설정 토큰은 Redis 에 TTL 과 함께).
 *
 * <ul>
 *   <li>{@code auth:password-reset:{토큰의 SHA-256}} → userId. Redis 가 새어도 링크를 만들 수 없게 토큰 그대로가 아니라 해시를 키로 쓴다.
 *   <li>{@code auth:password-reset-user:{userId}} → 그 사용자의 가장 최근에 보낸 토큰 해시. 새 링크를 보내면 이전 링크를 무효로 하는 데 쓴다.
 *   <li>{@code auth:password-reset-cooldown:{userId}} → 다시 보내기를 막는 표시.
 * </ul>
 */
@Repository
@RequiredArgsConstructor
public class PasswordResetTokenRepository {

    private static final String TOKEN_KEY_PREFIX = "auth:password-reset:";
    private static final String USER_KEY_PREFIX = "auth:password-reset-user:";
    private static final String COOLDOWN_KEY_PREFIX = "auth:password-reset-cooldown:";

    /** KEYS[1] 사용자 키. ARGV[1] 새 해시, ARGV[2] 유효 시간(밀리초), ARGV[3] 토큰 키 앞부분. 이전 토큰을 지우고 새 토큰을 최근 것으로 적는다. */
    private static final RedisScript<Long> REPLACE_PREVIOUS = new DefaultRedisScript<>("""
            local previous = redis.call('GET', KEYS[1])
            if previous and previous ~= ARGV[1] then
                redis.call('DEL', ARGV[3] .. previous)
            end
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            return 1
            """, Long.class);

    /** KEYS[1] 토큰 키를 꺼내며 지운다. ARGV[1] 사용자 키 앞부분, ARGV[2] 해시. 사용자 키가 이 토큰을 가리키면 함께 지운다. */
    private static final RedisScript<String> CONSUME = new DefaultRedisScript<>("""
            local userId = redis.call('GETDEL', KEYS[1])
            if userId then
                local userKey = ARGV[1] .. userId
                if redis.call('GET', userKey) == ARGV[2] then
                    redis.call('DEL', userKey)
                end
            end
            return userId
            """, String.class);

    /** KEYS[1] 사용자 키. ARGV[1] 토큰 키 앞부분. 사용자 키가 가리키는 토큰과 사용자 키를 함께 지운다. */
    private static final RedisScript<Long> DELETE_BY_USER = new DefaultRedisScript<>("""
            local latest = redis.call('GET', KEYS[1])
            if latest then
                redis.call('DEL', ARGV[1] .. latest)
            end
            return redis.call('DEL', KEYS[1])
            """, Long.class);

    private final StringRedisTemplate redis;

    /**
     * 다시 보내기 대기 표시를 건다. 이미 걸려 있으면 false.
     *
     * <p>있는지 보고 거는 것을 한 번에 해서, 동시에 두 번 눌러도 한 번만 통과한다.
     */
    public boolean tryStartCooldown(long userId, Duration cooldown) {
        Boolean started = redis.opsForValue().setIfAbsent(COOLDOWN_KEY_PREFIX + userId, "1", cooldown);
        return Boolean.TRUE.equals(started);
    }

    /** 다시 보내기 대기 표시를 지운다. 메일을 보내지 못했을 때 바로 다시 받을 수 있게 한다. */
    public void clearCooldown(long userId) {
        redis.delete(COOLDOWN_KEY_PREFIX + userId);
    }

    /** 새 토큰을 저장한다. 이전 토큰은 그대로 둔다. 메일을 보낸 뒤 {@link #replacePrevious} 로 이전 토큰을 무효로 한다. */
    public void save(String token, long userId, Duration ttl) {
        redis.opsForValue().set(tokenKey(token), Long.toString(userId), ttl);
    }

    /** 메일을 보낸 토큰을 최근 것으로 적고, 그 사용자의 이전 토큰을 지워 이전 링크를 쓸 수 없게 한다. */
    public void replacePrevious(String token, long userId, Duration ttl) {
        redis.execute(
                REPLACE_PREVIOUS,
                List.of(USER_KEY_PREFIX + userId),
                hash(token),
                Long.toString(ttl.toMillis()),
                TOKEN_KEY_PREFIX);
    }

    /** 그 사용자에게 보낸 링크를 쓸 수 없게 한다. 링크를 쓰지 않고 비밀번호를 바꿨을 때 부른다. */
    public void deleteByUserId(long userId) {
        redis.execute(DELETE_BY_USER, List.of(USER_KEY_PREFIX + userId), TOKEN_KEY_PREFIX);
    }

    /** 메일을 보내지 못한 토큰을 지운다. */
    public void delete(String token) {
        redis.delete(tokenKey(token));
    }

    /**
     * 토큰을 꺼내면서 지운다. 한 번만 쓸 수 있다. 없거나 만료됐으면 빈 값.
     *
     * <p>꺼내기와 지우기를 한 번에 해서, 같은 링크로 동시에 두 번 보내도 한 번만 통과한다.
     */
    public Optional<Long> consume(String token) {
        String hash = hash(token);
        String userId = redis.execute(CONSUME, List.of(TOKEN_KEY_PREFIX + hash), USER_KEY_PREFIX, hash);
        return Optional.ofNullable(userId).map(Long::parseLong);
    }

    static String tokenKey(String token) {
        return TOKEN_KEY_PREFIX + hash(token);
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
