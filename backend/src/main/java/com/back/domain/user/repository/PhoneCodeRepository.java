package com.back.domain.user.repository;

import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * 휴대폰 인증 코드를 Redis 에 둔다 (명세 0장: 인증 코드는 Redis 에 TTL 과 함께).
 *
 * <ul>
 *   <li>{@code user:phone-code:{userId}} → 해시 {@code phone}(코드를 받은 번호), {@code code}, {@code attempts}(틀린 횟수).
 *       회원마다 하나라서 다시 보내면 이전 코드는 무효가 된다.
 *   <li>{@code user:phone-code-cooldown:user:{userId}}, {@code user:phone-code-cooldown:phone:{번호}} → 다시 보내기를 막는
 *       표시. 한 회원이 번호를 바꿔 가며 보내는 것과, 여러 계정으로 한 번호에 보내는 것을 모두 막는다.
 * </ul>
 */
@Repository
@RequiredArgsConstructor
public class PhoneCodeRepository {

    private static final String CODE_KEY_PREFIX = "user:phone-code:";
    private static final String USER_COOLDOWN_KEY_PREFIX = "user:phone-code-cooldown:user:";
    private static final String PHONE_COOLDOWN_KEY_PREFIX = "user:phone-code-cooldown:phone:";

    /** KEYS 가운데 하나라도 있으면 아무것도 하지 않고 0. 없으면 모두 ARGV[1] 밀리초 동안 건다. */
    private static final RedisScript<Long> START_COOLDOWN = new DefaultRedisScript<>("""
            if redis.call('EXISTS', KEYS[1], KEYS[2]) > 0 then
                return 0
            end
            redis.call('SET', KEYS[1], '1', 'PX', ARGV[1])
            redis.call('SET', KEYS[2], '1', 'PX', ARGV[1])
            return 1
            """, Long.class);

    /** KEYS[1] 을 번호(ARGV[1]), 새 코드(ARGV[2]), 틀린 횟수 0 으로 바꾸고 ARGV[3] 밀리초 뒤에 사라지게 한다. */
    private static final RedisScript<Long> SAVE = new DefaultRedisScript<>("""
            redis.call('DEL', KEYS[1])
            redis.call('HSET', KEYS[1], 'phone', ARGV[1], 'code', ARGV[2], 'attempts', '0')
            return redis.call('PEXPIRE', KEYS[1], ARGV[3])
            """, Long.class);

    /** 번호(ARGV[1])와 코드(ARGV[2])를 비교한다. 맞으면 지운다. 코드가 틀리면 횟수를 올리고, ARGV[3] 번째로 틀리면 지운다. */
    private static final RedisScript<String> CONSUME = new DefaultRedisScript<>("""
            local saved = redis.call('HMGET', KEYS[1], 'phone', 'code')
            if not saved[2] or saved[1] ~= ARGV[1] then
                return 'EXPIRED'
            end
            if saved[2] == ARGV[2] then
                redis.call('DEL', KEYS[1])
                return 'MATCH'
            end
            local attempts = redis.call('HINCRBY', KEYS[1], 'attempts', 1)
            if attempts >= tonumber(ARGV[3]) then
                redis.call('DEL', KEYS[1])
                return 'EXPIRED'
            end
            return 'MISMATCH'
            """, String.class);

    private final StringRedisTemplate redis;

    /** 코드 확인 결과. */
    public enum ConsumeResult {
        /** 맞음. 코드는 지워져 다시 쓸 수 없다. */
        MATCH,
        /** 틀림. 아직 다시 해 볼 수 있다. */
        MISMATCH,
        /** 그 번호로 보낸 코드가 없거나, 만료됐거나, 너무 많이 틀려 지워짐. */
        EXPIRED
    }

    /** 회원과 번호 양쪽에 대기 표시를 건다. 어느 한쪽이라도 이미 걸려 있으면 아무것도 바꾸지 않고 false. */
    public boolean tryStartCooldown(long userId, String phoneNumber, Duration cooldown) {
        Long started =
                redis.execute(START_COOLDOWN, cooldownKeys(userId, phoneNumber), Long.toString(cooldown.toMillis()));
        return Long.valueOf(1).equals(started);
    }

    /** 대기 표시를 지운다. 문자를 보내지 못했을 때 바로 다시 받을 수 있게 한다. */
    public void clearCooldown(long userId, String phoneNumber) {
        redis.delete(cooldownKeys(userId, phoneNumber));
    }

    /** 새 코드를 저장한다. 그 회원의 이전 코드와 틀린 횟수는 지워진다. */
    public void save(long userId, String phoneNumber, String code, Duration ttl) {
        redis.execute(SAVE, List.of(CODE_KEY_PREFIX + userId), phoneNumber, code, Long.toString(ttl.toMillis()));
    }

    /**
     * 코드가 맞으면 지우고 {@link ConsumeResult#MATCH}. 틀리면 횟수를 올리고, {@code maxAttempts} 번째로 틀리면 코드를 지운다.
     *
     * <p>스크립트 하나로 해서, 틀린 코드를 동시에 많이 보내도 {@code maxAttempts} 번까지만 비교된다.
     */
    public ConsumeResult consume(long userId, String phoneNumber, String code, int maxAttempts) {
        String result = redis.execute(
                CONSUME, List.of(CODE_KEY_PREFIX + userId), phoneNumber, code, Integer.toString(maxAttempts));
        return ConsumeResult.valueOf(result);
    }

    /** 그 회원의 코드를 지운다. 탈퇴할 때 부른다. */
    public void deleteByUserId(long userId) {
        redis.delete(CODE_KEY_PREFIX + userId);
    }

    private static List<String> cooldownKeys(long userId, String phoneNumber) {
        return List.of(USER_COOLDOWN_KEY_PREFIX + userId, PHONE_COOLDOWN_KEY_PREFIX + phoneNumber);
    }
}
