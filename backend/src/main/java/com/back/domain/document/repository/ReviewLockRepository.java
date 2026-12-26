package com.back.domain.document.repository;

import com.back.domain.ai.config.AiProperties;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/**
 * 진행 중인 AI 검토를 표시하는 Redis 잠금. 값은 {@code 토큰|버전 id|시작 시각}이다.
 *
 * <p>같은 버전만 막고, 같은 사용자라도 다른 버전은 함께 검토할 수 있다.
 */
@Repository
public class ReviewLockRepository {

    /** 비어 있으면 잡고 null 을, 이미 있으면 지금 값을 준다. 한 번에 해야 그 사이 풀린 잠금 때문에 시작 시각을 모르는 일이 없다. */
    private static final RedisScript<String> ACQUIRE = RedisScript.of("""
            local current = redis.call('GET', KEYS[1])
            if current then
                return current
            end
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            return nil
            """, String.class);

    /** 내가 잡은 잠금만 푼다. 유효 시간이 지나 다른 요청이 잡은 잠금은 그대로 둔다. */
    private static final RedisScript<Long> RELEASE = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Duration ttl;

    public ReviewLockRepository(StringRedisTemplate redis, AiProperties aiProperties) {
        this.redis = redis;
        // 서버가 죽으면 이만큼 뒤에 저절로 풀린다. AI 를 기다리는 시간보다 길어야 한다
        this.ttl = aiProperties.timeout().plusMinutes(1);
    }

    private static String key(Long versionId) {
        return "lock:review:" + versionId;
    }

    /**
     * 잠금을 잡아 본다.
     *
     * @return 이미 진행 중인 검토. 비어 있으면 {@code lock} 을 잡은 것이다
     */
    public Optional<ReviewLock> acquire(ReviewLock lock) {
        String current =
                redis.execute(ACQUIRE, List.of(key(lock.versionId())), lock.toValue(), String.valueOf(ttl.toMillis()));
        return Optional.ofNullable(current).map(ReviewLock::parse);
    }

    public void release(ReviewLock lock) {
        redis.execute(RELEASE, List.of(key(lock.versionId())), lock.toValue());
    }

    /** 내가 잡은 잠금이 아직 그대로인지. 유효 시간이 지나 사라졌거나 다른 요청이 잡았으면 거짓이다. */
    public boolean isHeld(ReviewLock lock) {
        return lock.toValue().equals(redis.opsForValue().get(key(lock.versionId())));
    }

    /** 받은 버전 가운데 지금 AI 가 검토하고 있는 것. */
    public Set<Long> findInProgress(Collection<Long> versionIds) {
        Set<Long> inProgress = new HashSet<>();
        List<String> keys = versionIds.stream().map(id -> key(id)).distinct().toList();
        redis.opsForValue().multiGet(keys).stream()
                .filter(Objects::nonNull)
                .forEach(value -> inProgress.add(ReviewLock.parse(value).versionId()));
        inProgress.retainAll(versionIds);
        return inProgress;
    }

    /**
     * 잠금 하나.
     *
     * @param token 누가 잡았는지 가리는 값
     * @param startedAt 검토를 시작한 시각 (한국 시간)
     */
    public record ReviewLock(String token, Long versionId, LocalDateTime startedAt) {

        public static ReviewLock of(Long versionId, LocalDateTime startedAt) {
            return new ReviewLock(UUID.randomUUID().toString(), versionId, startedAt);
        }

        private static ReviewLock parse(String value) {
            String[] parts = value.split("\\|", 3);
            return new ReviewLock(parts[0], Long.valueOf(parts[1]), LocalDateTime.parse(parts[2]));
        }

        private String toValue() {
            return token + "|" + versionId + "|" + startedAt;
        }
    }
}
