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
 * Refresh 토큰을 Redis 에 둔다 (명세 '정할 것' 4, 2026-12-23 Redis 로 정함).
 *
 * <p>토큰 원문은 저장하지 않고 SHA-256 값만 저장한다. Redis 가 새어도 그 값으로는 로그인할 수 없다.
 *
 * <ul>
 *   <li>{@code auth:refresh:{토큰 해시}} → {@code 사용자 ID:비밀번호 표식}. 유효 시간이 지나면 Redis 가 지운다.
 *   <li>{@code auth:refresh-user:{사용자 ID}} → 그 사용자의 토큰 해시 모음. 비밀번호를 바꾸거나 탈퇴할 때 한꺼번에 지우려고 둔다.
 * </ul>
 */
@Repository
@RequiredArgsConstructor
public class RefreshTokenRepository {

    private static final String TOKEN_KEY_PREFIX = "auth:refresh:";
    private static final String USER_KEY_PREFIX = "auth:refresh-user:";

    /**
     * KEYS[1] 쓴 토큰 키, KEYS[2] 새 토큰 키. ARGV[1] 유예 시간(밀리초), ARGV[2] 새 토큰의 유효 시간(밀리초), ARGV[3] 사용자 키 앞부분, ARGV[4]
     * 새 해시. 쓴 토큰의 남은 시간을 줄이고 같은 사용자의 새 토큰을 건다.
     */
    private static final RedisScript<String> ROTATE = new DefaultRedisScript<>("""
            local session = redis.call('GET', KEYS[1])
            if session then
                local userKey = ARGV[3] .. string.match(session, '^%d+')
                redis.call('PEXPIRE', KEYS[1], ARGV[1], 'LT')
                redis.call('SET', KEYS[2], session, 'PX', ARGV[2])
                redis.call('SADD', userKey, ARGV[4])
                redis.call('PEXPIRE', userKey, ARGV[2])
            end
            return session
            """, String.class);

    /** KEYS[1] 사용자 키. ARGV[1] 토큰 키 앞부분. 모음에 있는 토큰과 모음을 함께 지운다. */
    private static final RedisScript<Long> DELETE_ALL = new DefaultRedisScript<>("""
            for _, hash in ipairs(redis.call('SMEMBERS', KEYS[1])) do
                redis.call('DEL', ARGV[1] .. hash)
            end
            return redis.call('DEL', KEYS[1])
            """, Long.class);

    private final StringRedisTemplate redis;

    /**
     * 토큰을 저장한다.
     *
     * @param passwordStamp 토큰을 만들 때의 비밀번호 표식. 토큰을 바꿔도 그대로 따라간다. 비밀번호가 없는 계정은 빈 문자열
     */
    public void save(String token, long userId, String passwordStamp, Duration ttl) {
        String hash = hash(token);
        String userKey = USER_KEY_PREFIX + userId;
        redis.opsForValue().set(TOKEN_KEY_PREFIX + hash, new RefreshSession(userId, passwordStamp).toValue(), ttl);
        redis.opsForSet().add(userKey, hash);
        // 모음은 가장 늦게 만든 토큰만큼 남긴다. 그 안의 지난 해시는 가리키는 키가 이미 없어 해가 없다.
        redis.expire(userKey, ttl);
    }

    /**
     * 토큰을 새 토큰으로 바꾼다. 쓴 토큰은 남은 시간이 {@code grace} 로 줄고, 그 시간 안에는 다시 쓸 수 있다. 쓴 토큰이 없거나 만료됐으면 새 토큰을
     * 만들지 않고 빈 값을 돌려준다.
     *
     * <p>탭 여러 개가 같은 쿠키로 동시에 토큰을 다시 받아도 모두 성공하게 하려는 것이다. 남은 시간은 줄이기만 하고 늘리지 않으므로(PEXPIRE LT), 유예 시간
     * 안에 계속 불러도 토큰을 살려 둘 수 없다.
     *
     * <p>꺼내기와 새로 걸기를 스크립트 하나로 한 번에 한다. 나눠 하면 그 사이에 {@link #deleteAllByUserId} 가 끼어들어, 모두 로그아웃시킨 뒤에도 새
     * 토큰이 남을 수 있다.
     */
    public Optional<RefreshSession> rotate(String token, String newToken, Duration newTtl, Duration grace) {
        String newHash = hash(newToken);
        String session = redis.execute(
                ROTATE,
                List.of(tokenKey(token), TOKEN_KEY_PREFIX + newHash),
                Long.toString(grace.toMillis()),
                Long.toString(newTtl.toMillis()),
                USER_KEY_PREFIX,
                newHash);
        return Optional.ofNullable(session).map(RefreshSession::parse);
    }

    /** 토큰을 꺼내면서 바로 지운다. 로그아웃처럼 다시 쓰면 안 될 때 쓴다. 없거나 만료됐으면 빈 값. */
    public Optional<Long> consume(String token) {
        String hash = hash(token);
        String session = redis.opsForValue().getAndDelete(TOKEN_KEY_PREFIX + hash);
        if (session == null) {
            return Optional.empty();
        }
        long userId = RefreshSession.parse(session).userId();
        redis.opsForSet().remove(USER_KEY_PREFIX + userId, hash);
        return Optional.of(userId);
    }

    /**
     * 그 사용자의 Refresh 토큰을 모두 지운다. 모든 기기에서 로그아웃된다.
     *
     * <p>모음을 읽고 지우는 것을 한 번에 해서, 그 사이에 생긴 토큰이 모음에서만 빠져 다음에 지우지 못하게 되는 일을 막는다.
     */
    public void deleteAllByUserId(long userId) {
        redis.execute(DELETE_ALL, List.of(USER_KEY_PREFIX + userId), TOKEN_KEY_PREFIX);
    }

    /**
     * 토큰에 묶인 값.
     *
     * @param passwordStamp 토큰을 만들 때의 비밀번호 표식. 지금 비밀번호의 표식과 다르면 그 토큰은 쓸 수 없다.
     */
    public record RefreshSession(long userId, String passwordStamp) {

        private String toValue() {
            return userId + ":" + passwordStamp;
        }

        private static RefreshSession parse(String value) {
            int colon = value.indexOf(':');
            // 표식을 넣기 전에 만든 토큰에는 사용자 ID 만 있다.
            return colon < 0
                    ? new RefreshSession(Long.parseLong(value), "")
                    : new RefreshSession(Long.parseLong(value.substring(0, colon)), value.substring(colon + 1));
        }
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
