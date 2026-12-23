package com.back.domain.auth.repository;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

/**
 * 가입 이메일 인증 코드를 Redis 에 둔다 (명세 0장: 인증 코드는 Redis 에 TTL 과 함께).
 *
 * <ul>
 *   <li>{@code auth:email-code:{이메일}} → 해시 {@code code}, {@code attempts}(틀린 횟수). 다시 보내면 덮어써서 이전 코드는 무효가
 *       된다.
 *   <li>{@code auth:email-code-cooldown:{이메일}} → 다시 보내기를 막는 표시. 있으면 아직 보낼 수 없다.
 * </ul>
 */
@Repository
@RequiredArgsConstructor
public class EmailCodeRepository {

    private static final String CODE_KEY_PREFIX = "auth:email-code:";
    private static final String COOLDOWN_KEY_PREFIX = "auth:email-code-cooldown:";
    private static final String CODE_FIELD = "code";
    private static final String ATTEMPTS_FIELD = "attempts";

    private final StringRedisTemplate redis;

    /**
     * 다시 보내기 대기 표시를 건다. 이미 걸려 있으면 false.
     *
     * <p>있는지 보고 거는 것을 한 번에 해서, 동시에 두 번 눌러도 한 번만 통과한다.
     */
    public boolean tryStartCooldown(String email, Duration cooldown) {
        Boolean started = redis.opsForValue().setIfAbsent(COOLDOWN_KEY_PREFIX + email, "1", cooldown);
        return Boolean.TRUE.equals(started);
    }

    /** 새 코드를 저장한다. 이전 코드와 틀린 횟수는 지워진다. */
    public void save(String email, String code, Duration ttl) {
        String key = CODE_KEY_PREFIX + email;
        redis.delete(key);
        redis.opsForHash().putAll(key, Map.of(CODE_FIELD, code, ATTEMPTS_FIELD, "0"));
        redis.expire(key, ttl);
    }

    /** 저장된 코드. 없거나 만료됐으면 빈 값. */
    public Optional<String> findCode(String email) {
        Object code = redis.opsForHash().get(CODE_KEY_PREFIX + email, CODE_FIELD);
        return Optional.ofNullable(code).map(Object::toString);
    }

    /** 틀린 횟수를 하나 올리고 올린 뒤의 값을 돌려준다. */
    public long increaseAttempts(String email) {
        String key = CODE_KEY_PREFIX + email;
        long attempts = redis.opsForHash().increment(key, ATTEMPTS_FIELD, 1);
        // 코드를 읽은 뒤 만료됐다면 increment 가 유효 시간 없는 키를 새로 만든다. 그런 키는 남기지 않는다.
        Long ttl = redis.getExpire(key);
        if (ttl != null && ttl < 0) {
            redis.delete(key);
        }
        return attempts;
    }

    /** 코드를 지운다. 맞혀서 썼거나, 너무 많이 틀려 무효로 할 때. */
    public void delete(String email) {
        redis.delete(CODE_KEY_PREFIX + email);
    }
}
