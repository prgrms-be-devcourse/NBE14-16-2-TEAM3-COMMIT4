package com.back.domain.posting.requirement;

import com.back.domain.posting.repository.JobPostingRepository;
import com.back.domain.posting.requirement.RequirementOrganizer.Outcome;
import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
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
    // 서버가 여러 대면 이름표를 먼저 쓴 서버만 돈다. 그래서 같은 공고를 두 번 부르지 않고 하루 상한도 함께 넘지 않는다.
    private static final String ROUND = "requirement:round";
    // 공고 하나를 다루는 시간보다 길다. 공고마다 늘리고, 서버가 죽으면 이만큼 뒤에 다른 서버가 돈다.
    private static final Duration ROUND_TTL = Duration.ofMinutes(10);

    private final JobPostingRepository jobPostingRepository;
    private final RequirementOrganizer organizer;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("requirement").factory());
    private final AtomicBoolean running = new AtomicBoolean();

    private final StringRedisTemplate redis;

    public RequirementJob(
            JobPostingRepository jobPostingRepository, RequirementOrganizer organizer, StringRedisTemplate redis) {
        this.redis = redis;
        this.jobPostingRepository = jobPostingRepository;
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
            organizeTargets();
        } finally {
            if (mine.equals(redis.opsForValue().get(ROUND))) {
                redis.delete(ROUND);
            }
        }
    }

    private void organizeTargets() {
        int attempted = 0;
        for (Long postingId : jobPostingRepository.findRequirementTargetIds()) {
            if (attempted >= BATCH || Thread.currentThread().isInterrupted()) {
                return;
            }
            redis.expire(ROUND, ROUND_TTL);
            Outcome outcome;
            try {
                outcome = organizer.organize(postingId);
            } catch (RuntimeException e) {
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
            if (outcome != Outcome.SKIPPED) {
                attempted++;
            }
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
