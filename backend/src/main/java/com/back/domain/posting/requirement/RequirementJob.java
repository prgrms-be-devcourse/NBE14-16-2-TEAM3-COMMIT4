package com.back.domain.posting.requirement;

import com.back.domain.posting.requirement.RequirementOrganizer.Outcome;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 10분마다 정리할 공고를 찾아 요건을 정리한다. AI 와 원문 사이트를 기다리는 동안 다른 예약 작업이 밀리지 않게 전용 스레드에서 돈다.
 */
@Slf4j
@Component
public class RequirementJob {

    // 한 회차에 해 보는 공고 수. 건너뛴 공고는 세지 않는다.
    private static final int BATCH = 20;
    // 서버가 여러 대면 이름표를 먼저 쓴 서버만 돌아 같은 공고를 두 번 부르는 낭비를 줄인다. 하루 상한은 DB 가 지킨다.
    private static final String ROUND = "requirement:round";
    // 공고 하나를 다루는 시간보다 길다. 공고마다 늘리고, 서버가 죽으면 이만큼 뒤에 다른 서버가 돈다.
    private static final Duration ROUND_TTL = Duration.ofMinutes(10);
    // 확인과 연장·해제 사이에 이름표가 넘어가지 않게 Redis 안에서 한 번에 한다.
    private static final RedisScript<Long> EXTEND = RedisScript.of(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('pexpire', KEYS[1], ARGV[2]) end"
                    + " return 0",
            Long.class);
    private static final RedisScript<Long> RELEASE = RedisScript.of(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) end return 0", Long.class);

    private final RequirementOrganizer organizer;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("requirement").factory());
    private final AtomicBoolean running = new AtomicBoolean();

    private final StringRedisTemplate redis;

    public RequirementJob(RequirementOrganizer organizer, StringRedisTemplate redis) {
        this.redis = redis;
        this.organizer = organizer;
    }

    @Scheduled(initialDelay = 1, fixedDelay = 10, timeUnit = TimeUnit.MINUTES)
    void start() {
        if (running.compareAndSet(false, true)) {
            executor.execute(() -> {
                try {
                    runRound();
                } catch (RuntimeException e) {
                    log.warn("요건 정리 회차 실패: {}", e.getClass().getName());
                } finally {
                    running.set(false);
                }
            });
        }
    }

    void runRound() {
        String mine = UUID.randomUUID().toString();
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(ROUND, mine, ROUND_TTL))) {
            return;
        }
        try {
            organizeTargets(mine);
        } finally {
            redis.execute(RELEASE, List.of(ROUND), mine);
        }
    }

    private void organizeTargets(String mine) {
        int attempted = 0;
        // 원문 읽기 한도가 찬 뒤 다시 고른 대상. 여기 없는 공고는 건너뛴다.
        Set<Long> remaining = null;
        RequirementOrganizer.Targets targets = organizer.targets();
        Queue<Long> imported = new ArrayDeque<>(targets.imported());
        // 가져온 공고가 먼저다. 수집 공고는 회사와 공공기관을 번갈아 해 보아, 먼저 쌓인 쪽이 하루 상한을 다 쓰지 않게 한다. 건너뛴 공고는 차례를
        // 쓰지 않는다.
        Queue<Long> turn = new ArrayDeque<>(targets.company());
        Queue<Long> next = new ArrayDeque<>(targets.publicJobs());
        while (!imported.isEmpty() || !turn.isEmpty() || !next.isEmpty()) {
            if (attempted >= BATCH || Thread.currentThread().isInterrupted()) {
                return;
            }
            Queue<Long> side = !imported.isEmpty() ? imported : !turn.isEmpty() ? turn : next;
            Long postingId = side.remove();
            if (remaining != null && !remaining.contains(postingId)) {
                continue;
            }
            // 이름표를 잃었으면 다른 서버가 돌고 있을 수 있어 그만둔다.
            if (redis.execute(EXTEND, List.of(ROUND), mine, String.valueOf(ROUND_TTL.toMillis())) != 1) {
                return;
            }
            Outcome outcome;
            try {
                outcome = organizer.organize(postingId);
            } catch (RuntimeException | Error e) {
                // 공고 하나의 실패는 종류와 상관없이 그 공고에서 끝낸다.
                // 예외 메시지에는 본문 조각이 섞일 수 있어 종류만 남긴다.
                log.warn(
                        "요건을 정리하지 못함 postingId={} error={}",
                        postingId,
                        e.getClass().getName());
                outcome = Outcome.FAILED;
            }
            if (outcome == Outcome.STOP) {
                return;
            }
            if (outcome == Outcome.EXHAUSTED) {
                remaining = new HashSet<>(organizer.targets().ids());
            } else if (outcome != Outcome.SKIPPED) {
                attempted++;
                if (side != imported) {
                    turn = side == turn ? next : turn;
                    next = side;
                }
            }
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
