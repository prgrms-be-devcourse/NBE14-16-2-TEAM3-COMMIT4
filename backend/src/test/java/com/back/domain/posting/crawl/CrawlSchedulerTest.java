package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.back.domain.recommendation.service.RecommendationNightlyJob;
import com.back.support.IntegrationTest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

/** 실행기와 마감 처리는 가짜를 쓰고, 예약 시각 이름표는 실제 Redis 로 확인한다. */
@IntegrationTest
@ExtendWith(OutputCaptureExtension.class)
class CrawlSchedulerTest {

    @Autowired
    private StringRedisTemplate redis;

    private final CrawlRunner runner = mock(CrawlRunner.class);
    private final PostingCloser closer = mock(PostingCloser.class);
    private final RecommendationNightlyJob recommendations = mock(RecommendationNightlyJob.class);
    private final List<CrawlScheduler> schedulers = new ArrayList<>();

    @BeforeEach
    void clearSlots() {
        redis.delete(List.of("crawl:slot:2027-04-01T04", "crawl:slot:2027-04-01T05"));
    }

    @AfterEach
    void shutdown() {
        schedulers.forEach(CrawlScheduler::shutdown);
    }

    private CrawlScheduler scheduler(StringRedisTemplate template, String now) {
        Clock clock = Clock.fixed(Instant.parse(now), ZoneId.of("Asia/Seoul"));
        CrawlScheduler scheduler = new CrawlScheduler(runner, closer, recommendations, template, clock);
        schedulers.add(scheduler);
        return scheduler;
    }

    // 한국 시간 2027-04-01 04:00
    private CrawlScheduler scheduler() {
        return scheduler(redis, "2027-03-31T19:00:00Z");
    }

    private static void await(Future<?> run) throws Exception {
        run.get(10, TimeUnit.SECONDS);
    }

    @Test
    @DisplayName("수집은 전용 스레드에서 돌아 부른 쪽을 붙잡지 않고, 도는 중에 다시 부르면 건너뛴다")
    void runsOnOwnThread(CapturedOutput output) throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Thread> crawlThread = new AtomicReference<>();
        doAnswer(invocation -> {
                    crawlThread.set(Thread.currentThread());
                    release.await(10, TimeUnit.SECONDS);
                    return null;
                })
                .when(runner)
                .run("all");
        CrawlScheduler scheduler = scheduler();

        Future<?> first = scheduler.start();

        assertThat(first.isDone()).isFalse();
        await(scheduler.start());
        assertThat(output).contains("앞 예약 수집이 끝나지 않아 건너뜀");

        release.countDown();
        await(first);
        assertThat(crawlThread.get()).isNotSameAs(Thread.currentThread());
        verify(runner, times(1)).run("all");
        verify(closer, times(1)).closeExpired();
    }

    @Test
    @DisplayName("전체 추천 계산은 수집과 마감 처리가 끝난 뒤에 시작한다. 겹치면 마감 처리가 교착으로 질 수 있다")
    void recommendationsStartAfterClosing() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
                    release.await(10, TimeUnit.SECONDS);
                    return null;
                })
                .when(runner)
                .run("all");

        Future<?> run = scheduler().start();

        verify(runner, timeout(10_000)).run("all");
        verifyNoInteractions(recommendations);
        release.countDown();
        await(run);
        InOrder order = inOrder(runner, closer, recommendations);
        order.verify(runner).run("all");
        order.verify(closer).closeExpired();
        order.verify(recommendations).start();
        // 따로 04:00 에 시작하면 수집과 겹친다
        assertThat(RecommendationNightlyJob.class.getDeclaredMethods())
                .noneMatch(method -> method.isAnnotationPresent(Scheduled.class));
    }

    @Test
    @DisplayName("예약은 한국 시간 새벽 4시에 하루 한 번이고, 수집을 시작한다")
    void scheduledAtFourInKorea() throws Exception {
        Scheduled scheduled =
                CrawlScheduler.class.getDeclaredMethod("runOnSchedule").getAnnotation(Scheduled.class);
        CronExpression cron = CronExpression.parse(scheduled.cron());
        ZonedDateTime first = cron.next(ZonedDateTime.of(2027, 4, 1, 0, 0, 0, 0, ZoneId.of(scheduled.zone())));

        assertThat(scheduled.zone()).isEqualTo("Asia/Seoul");
        assertThat(first.toLocalDateTime()).isEqualTo(LocalDateTime.of(2027, 4, 1, 4, 0));
        assertThat(cron.next(first).toLocalDateTime()).isEqualTo(LocalDateTime.of(2027, 4, 2, 4, 0));

        scheduler().runOnSchedule();

        verify(runner, timeout(10_000)).run("all");
    }

    @Test
    @DisplayName("서버가 여러 대여도 같은 시각의 예약은 한 번만 돌고, 다음 시각에는 다시 돈다")
    void oncePerSlot() throws Exception {
        await(scheduler().start());
        await(scheduler(redis, "2027-03-31T19:00:59Z").start());

        verify(runner, times(1)).run("all");
        verify(closer, times(1)).closeExpired();
        assertThat(redis.getExpire("crawl:slot:2027-04-01T04", TimeUnit.MINUTES))
                .isBetween(58L, 60L);

        await(scheduler(redis, "2027-03-31T20:00:00Z").start());

        verify(runner, times(2)).run("all");
    }

    @Test
    @DisplayName("Redis 에 붙지 못하면 그 회차는 돌지 않고 기록한다")
    void redisDown(CapturedOutput output) throws Exception {
        StringRedisTemplate down = mock(StringRedisTemplate.class);
        when(down.opsForValue()).thenThrow(new RedisConnectionFailureException("down"));

        await(scheduler(down, "2027-03-31T19:00:00Z").start());

        verifyNoInteractions(runner, closer, recommendations);
        assertThat(output).contains("예약 수집 건너뜀").contains("RedisConnectionFailureException");
    }

    @Test
    @DisplayName("수집이 터져도 마감 처리와 추천 계산은 돌고, 마감 처리가 터져도 다음 예약은 돈다")
    void failureDoesNotStopTheRest(CapturedOutput output) throws Exception {
        doThrow(new IllegalStateException("본문표시글")).when(runner).run("all");
        doThrow(new IllegalStateException("본문표시글")).when(closer).closeExpired();

        await(scheduler().start());
        await(scheduler(redis, "2027-03-31T20:00:00Z").start());

        verify(runner, times(2)).run("all");
        verify(closer, times(2)).closeExpired();
        verify(recommendations, times(2)).start();
        assertThat(output).contains("IllegalStateException").doesNotContain("본문표시글");
    }
}
