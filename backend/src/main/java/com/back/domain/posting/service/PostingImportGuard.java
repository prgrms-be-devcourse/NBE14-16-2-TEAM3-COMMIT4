package com.back.domain.posting.service;

import com.back.domain.posting.crawl.PostingImportProperties;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 가져오기 요청의 제한. 사용자마다 한 번에 하나, 1분에 10번, 새 공고는 하루 설정한 수까지.
 *
 * <p>하루 횟수는 잠금을 잡은 동안 확인하고 올려서 넘지 않는다. Redis 를 비우면 0 부터 다시 센다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class PostingImportGuard {

    private static final int PER_MINUTE = 10;
    // 읽기 전체 시간(20초)보다 길다.
    private static final Duration LOCK_TTL = Duration.ofSeconds(60);
    private static final Duration COUNT_TTL = Duration.ofDays(2);
    // 올리기와 만료 시간 걸기를 한 번에 한다.
    private static final RedisScript<Long> HIT = RedisScript.of(
            "local n = redis.call('incr', KEYS[1]) if n == 1 then redis.call('pexpire', KEYS[1], ARGV[1]) end return n",
            Long.class);
    private static final RedisScript<Long> RELEASE = RedisScript.of(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) end return 0", Long.class);

    private final StringRedisTemplate redis;
    private final PostingImportProperties properties;
    private final Clock clock;

    <T> T run(long userId, Supplier<T> work) {
        Long hits = redis.execute(HIT, List.of("import:rate:" + userId), "60000");
        if (hits > PER_MINUTE) {
            throw new BusinessException(ErrorCode.TOO_MANY_REQUESTS);
        }
        String lock = "lock:import:" + userId;
        String mine = UUID.randomUUID().toString();
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(lock, mine, LOCK_TTL))) {
            throw new BusinessException(ErrorCode.IMPORT_IN_PROGRESS);
        }
        try {
            return work.get();
        } finally {
            try {
                redis.execute(RELEASE, List.of(lock), mine);
            } catch (RuntimeException e) {
                // 저장을 마친 요청이 실패로 보이면 안 된다. 잠금은 만료로 풀린다.
                log.warn("가져오기 잠금을 풀지 못함 error={}", e.getClass().getName());
            }
        }
    }

    void requireDailyRoom(long userId) {
        LocalDate today = LocalDate.now(clock);
        String used = redis.opsForValue().get(countKey(userId, today));
        if (used != null && Integer.parseInt(used) >= properties.dailyLimit()) {
            throw new BusinessException(
                    ErrorCode.DAILY_IMPORT_LIMIT_EXCEEDED,
                    Map.of(
                            "resetAt",
                            today.plusDays(1).atStartOfDay(clock.getZone()).toOffsetDateTime()));
        }
    }

    void countNew(long userId) {
        try {
            redis.execute(HIT, List.of(countKey(userId, LocalDate.now(clock))), String.valueOf(COUNT_TTL.toMillis()));
        } catch (RuntimeException e) {
            log.warn("가져오기 횟수를 올리지 못함 error={}", e.getClass().getName());
        }
    }

    private static String countKey(long userId, LocalDate day) {
        return "import:count:" + userId + ":" + day;
    }
}
