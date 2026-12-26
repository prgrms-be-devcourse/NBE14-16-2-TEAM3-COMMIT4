package com.back.domain.posting.crawl;

import com.back.domain.recommendation.service.RecommendationNightlyJob;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 예약 수집 한 회차. 예약 작업은 스레드 하나를 함께 쓰므로, 오래 걸리는 수집은 전용 스레드에서 돌려 다른 작업(파일 삭제 등)을 막지
 * 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CrawlScheduler {

    private static final DateTimeFormatter SLOT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH");
    // 서버끼리 시계가 조금 달라도 한 번만 돌도록, 끝나도 지우지 않고 남겨 둔다.
    private static final Duration SLOT_TTL = Duration.ofHours(1);

    private final CrawlRunner runner;
    private final PostingCloser closer;
    private final RecommendationNightlyJob recommendations;
    private final StringRedisTemplate redis;
    private final Clock clock;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(task -> new Thread(task, "crawl"));
    private Future<?> current = CompletableFuture.completedFuture(null);

    /**
     * 이번 시각의 수집을 시작하고 바로 돌아온다.
     *
     * @return 이번 회차가 끝났는지 볼 수 있는 값
     */
    public synchronized Future<?> start() {
        if (!current.isDone()) {
            log.warn("앞 예약 수집이 끝나지 않아 건너뜀");
            return CompletableFuture.completedFuture(null);
        }
        String slot = LocalDateTime.now(clock).format(SLOT);
        current = executor.submit(() -> runOnce(slot));
        return current;
    }

    // test 프로필에서는 예약을 켜지 않는다(SchedulingConfig).
    @Scheduled(cron = "0 0 4 * * *", zone = "Asia/Seoul")
    @SuppressWarnings("FutureReturnValueIgnored") // 실패는 runOnce 안에서 기록한다.
    void runOnSchedule() {
        start();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    private void runOnce(String slot) {
        try {
            // 서버가 여러 대면 이름표를 먼저 쓴 서버만 돈다.
            if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent("crawl:slot:" + slot, "1", SLOT_TTL))) {
                return;
            }
        } catch (RuntimeException e) {
            log.warn("예약 수집 건너뜀 error={}", e.getClass().getName());
            return;
        }
        isolate("수집", () -> runner.run("all"));
        isolate("마감 처리", closer::closeExpired);
        // 마감 처리와 겹치면 교착이 날 수 있어 끝난 뒤에 시작한다. 계산은 자기 스레드에서 돈다.
        isolate("추천 계산", recommendations::start);
    }

    /** 한 단계가 실패해도 다음 단계는 돈다. 예외 메시지는 본문 조각을 담을 수 있어 남기지 않는다. */
    private void isolate(String step, Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            log.warn("예약 {} 실패 error={}", step, e.getClass().getName());
        }
    }
}
