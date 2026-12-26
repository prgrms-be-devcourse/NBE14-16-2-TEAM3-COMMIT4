package com.back.domain.analysis.repository;

import com.back.domain.ai.config.AiProperties;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

/** 진행 중인 분석을 표시하는 사용자별 Redis 잠금. 값은 {@code 토큰|공고 id|시작 시각}이다. */
@Repository
public class AnalysisLockRepository {

    /** 비어 있으면 잡고 null 을, 이미 있으면 지금 값을 준다. */
    private static final RedisScript<String> ACQUIRE = RedisScript.of("""
            local current = redis.call('GET', KEYS[1])
            if current then
                return current
            end
            redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2])
            return nil
            """, String.class);

    /** 내가 잡은 잠금만 푼다. */
    private static final RedisScript<Long> RELEASE = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
                return redis.call('DEL', KEYS[1])
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final Duration ttl;

    public AnalysisLockRepository(StringRedisTemplate redis, AiProperties aiProperties) {
        this.redis = redis;
        // 서버가 죽으면 이만큼 뒤에 저절로 풀린다. AI 를 기다리는 시간보다 길어야 한다
        this.ttl = aiProperties.timeout().plusMinutes(1);
    }

    private static String key(Long userId) {
        return "lock:analysis:" + userId;
    }

    /** @return 이미 진행 중인 분석. 비어 있으면 {@code lock} 을 잡은 것이다 */
    public Optional<AnalysisLock> acquire(Long userId, AnalysisLock lock) {
        String current = redis.execute(ACQUIRE, List.of(key(userId)), lock.toValue(), String.valueOf(ttl.toMillis()));
        return Optional.ofNullable(current).map(AnalysisLock::parse);
    }

    public Optional<AnalysisLock> find(Long userId) {
        return Optional.ofNullable(redis.opsForValue().get(key(userId))).map(AnalysisLock::parse);
    }

    public void release(Long userId, AnalysisLock lock) {
        redis.execute(RELEASE, List.of(key(userId)), lock.toValue());
    }

    /**
     * @param token 누가 잡았는지 가리는 값
     * @param startedAt 분석을 시작한 시각 (한국 시간)
     */
    public record AnalysisLock(String token, Long postingId, LocalDateTime startedAt) {

        public static AnalysisLock of(Long postingId, LocalDateTime startedAt) {
            return new AnalysisLock(UUID.randomUUID().toString(), postingId, startedAt);
        }

        private static AnalysisLock parse(String value) {
            String[] parts = value.split("\\|", 3);
            return new AnalysisLock(parts[0], Long.valueOf(parts[1]), LocalDateTime.parse(parts[2]));
        }

        private String toValue() {
            return token + "|" + postingId + "|" + startedAt;
        }
    }
}
