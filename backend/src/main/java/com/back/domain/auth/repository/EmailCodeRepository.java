package com.back.domain.auth.repository;

import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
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

    /** KEYS[1] 을 새 코드(ARGV[1])와 틀린 횟수 0 으로 바꾸고 ARGV[2] 밀리초 뒤에 사라지게 한다. */
    private static final RedisScript<Long> SAVE = new DefaultRedisScript<>("""
            redis.call('DEL', KEYS[1])
            redis.call('HSET', KEYS[1], 'code', ARGV[1], 'attempts', '0')
            return redis.call('PEXPIRE', KEYS[1], ARGV[2])
            """, Long.class);

    /** 코드(ARGV[1])를 비교한다. 틀리면 횟수를 올리고, ARGV[2] 번째로 틀리면 지운다. */
    private static final RedisScript<String> VERIFY = new DefaultRedisScript<>("""
            local saved = redis.call('HGET', KEYS[1], 'code')
            if not saved then
                return 'EXPIRED'
            end
            if saved == ARGV[1] then
                return 'MATCH'
            end
            local attempts = redis.call('HINCRBY', KEYS[1], 'attempts', 1)
            if attempts >= tonumber(ARGV[2]) then
                redis.call('DEL', KEYS[1])
                return 'EXPIRED'
            end
            return 'MISMATCH'
            """, String.class);

    private final StringRedisTemplate redis;

    /** 코드 확인 결과. */
    public enum VerifyResult {
        /** 맞음. */
        MATCH,
        /** 틀림. 아직 다시 해 볼 수 있다. */
        MISMATCH,
        /** 코드가 없거나, 만료됐거나, 너무 많이 틀려 지워짐. */
        EXPIRED
    }

    /**
     * 다시 보내기 대기 표시를 건다. 이미 걸려 있으면 false.
     *
     * <p>있는지 보고 거는 것을 한 번에 해서, 동시에 두 번 눌러도 한 번만 통과한다.
     */
    public boolean tryStartCooldown(String email, Duration cooldown) {
        Boolean started = redis.opsForValue().setIfAbsent(COOLDOWN_KEY_PREFIX + email, "1", cooldown);
        return Boolean.TRUE.equals(started);
    }

    /** 다시 보내기 대기 표시를 지운다. 메일을 보내지 못했을 때 바로 다시 받을 수 있게 한다. */
    public void clearCooldown(String email) {
        redis.delete(COOLDOWN_KEY_PREFIX + email);
    }

    /** 새 코드를 저장한다. 이전 코드와 틀린 횟수는 지워진다. 지우기, 저장, 유효 시간을 스크립트 하나로 한 번에 한다. */
    public void save(String email, String code, Duration ttl) {
        redis.execute(SAVE, List.of(CODE_KEY_PREFIX + email), code, Long.toString(ttl.toMillis()));
    }

    /**
     * 코드가 맞는지 본다. 틀리면 틀린 횟수를 올리고, {@code maxAttempts} 번째로 틀리면 코드를 지운다. 맞혀도 지우지 않는다(가입이 끝난 뒤 {@link
     * #delete}).
     *
     * <p>비교와 횟수 올리기를 스크립트 하나로 해서, 틀린 코드를 동시에 많이 보내도 {@code maxAttempts} 번까지만 비교된다.
     */
    public VerifyResult verify(String email, String code, int maxAttempts) {
        String result = redis.execute(VERIFY, List.of(CODE_KEY_PREFIX + email), code, Integer.toString(maxAttempts));
        return VerifyResult.valueOf(result);
    }

    /** 코드를 지운다. 가입이 끝났거나, 너무 많이 틀려 무효로 할 때. */
    public void delete(String email) {
        redis.delete(CODE_KEY_PREFIX + email);
    }
}
