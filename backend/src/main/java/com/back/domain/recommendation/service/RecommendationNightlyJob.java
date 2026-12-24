package com.back.domain.recommendation.service;

import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** 매일 새벽 전체를 다시 계산한다. 회원이 일으킨 계산이 밀리지 않고 다른 예약 작업도 막지 않게 따로 스레드를 쓴다. */
@Slf4j
@Component
public class RecommendationNightlyJob {

    private final RecommendationService service;
    private final StringRedisTemplate redis;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("recommendation-nightly").factory());

    public RecommendationNightlyJob(RecommendationService service, StringRedisTemplate redis, Clock clock) {
        this.service = service;
        this.redis = redis;
        this.clock = clock;
    }

    @Scheduled(cron = "0 0 4 * * *", zone = "Asia/Seoul")
    void start() {
        executor.execute(() -> {
            try {
                run();
            } catch (RuntimeException e) {
                log.warn("새벽 추천 계산 실패: {}", e.getClass().getName());
            }
        });
    }

    void run() {
        // 서버가 여러 대면 이름표를 먼저 쓴 서버만 돈다
        String today = "recommendation:nightly:" + LocalDate.now(clock);
        if (Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(today, "1", Duration.ofDays(1)))) {
            service.calculateAll();
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
