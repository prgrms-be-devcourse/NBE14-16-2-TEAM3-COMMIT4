package com.back.domain.recommendation.service;

import com.back.domain.career.repository.CareerProfileRepository;
import com.back.domain.notification.event.NotificationEvent.PostingsRecommended;
import com.back.domain.recommendation.repository.RecommendationNoticeRepository;
import com.back.domain.recommendation.repository.RecommendationNoticeRepository.Candidate;
import com.back.domain.recommendation.repository.RecommendationNoticeRepository.NewPosting;
import com.back.domain.recommendation.repository.RecommendationScoreRepository;
import com.back.domain.recommendation.repository.RecommendationWriter;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** 새 추천 공고를 회원마다 모아 알림 이벤트 하나로 내보낸다. 문구를 만들고 저장하는 일은 알림 쪽이 한다. */
@Slf4j
@Component
public class RecommendationNoticeJob {

    private static final Duration RETRY_PERIOD = Duration.ofDays(3);

    private final RecommendationService service;
    private final RecommendationNoticeRepository notices;
    private final RecommendationScoreRepository scores;
    private final RecommendationWriter writer;
    private final CareerProfileRepository careerProfiles;
    private final ApplicationEventPublisher events;
    private final RecommendationMetrics metrics;
    private final StringRedisTemplate redis;
    private final Clock clock;
    private final TransactionTemplate transaction;

    // 오래 걸려도 다른 예약 작업이 밀리지 않게 따로 스레드를 쓴다
    private final ExecutorService executor = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("recommendation-notice").factory());

    public RecommendationNoticeJob(
            RecommendationService service,
            RecommendationNoticeRepository notices,
            RecommendationScoreRepository scores,
            RecommendationWriter writer,
            CareerProfileRepository careerProfiles,
            ApplicationEventPublisher events,
            RecommendationMetrics metrics,
            StringRedisTemplate redis,
            Clock clock,
            PlatformTransactionManager transactionManager) {
        this.service = service;
        this.notices = notices;
        this.scores = scores;
        this.writer = writer;
        this.careerProfiles = careerProfiles;
        this.events = events;
        this.metrics = metrics;
        this.redis = redis;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    // test 프로필에서는 예약을 켜지 않는다(SchedulingConfig)
    @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Seoul")
    void runOnSchedule() {
        executor.execute(() -> {
            try {
                run();
            } catch (RuntimeException e) {
                log.warn("아침 추천 알림 실패 error={}", e.getClass().getName());
            }
        });
    }

    void run() {
        // 서버가 여러 대거나 다시 켜져도 하루 한 번: 이름표를 먼저 쓴 쪽만 돈다
        String today = "recommendation:notice:" + LocalDate.now(clock);
        if (!Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(today, "1", Duration.ofDays(1)))) {
            return;
        }
        List<NewPosting> postings = notices.findNewPostings(LocalDate.now(clock));
        if (postings.isEmpty()) {
            return;
        }
        List<Long> postingIds = postings.stream().map(NewPosting::id).toList();
        boolean failed = false;
        for (long userId : scores.findAllUserIdsToCalculate()) {
            // 한 회원의 실패로 남은 회원을 거르지 않는다. 메시지에는 값이 섞일 수 있어 종류만 남긴다
            try {
                // 정리가 막 끝났거나 계산이 빠진 공고도 점수가 생긴 뒤에 고른다. 계산하지 못한 공고는 옛 점수로 보내지 않는다
                List<Long> uncalculated = service.calculateForPostings(userId, postingIds);
                failed |= !uncalculated.isEmpty();
                List<Long> calculated = new ArrayList<>(postingIds);
                calculated.removeAll(new HashSet<>(uncalculated));
                if (!calculated.isEmpty()) {
                    notify(userId, calculated);
                }
            } catch (RuntimeException e) {
                failed = true;
                metrics.noticeFailed();
                log.warn(
                        "추천 알림을 보내지 못함 userId={} error={}", userId, e.getClass().getName());
            }
        }
        // 끝까지 돈 뒤에 적는다. 중간에 꺼지거나 실패가 있으면 다음 날 이어지고, 이미 받은 회원은 알린 시각이 막는다
        LocalDateTime now = now();
        notices.markProcessed(failed ? olderThanRetryPeriod(postings, now) : postings, now);
    }

    // 늘 실패하는 회원이 있어도 공고가 끝없이 남지 않게 한다. 요건 정리가 늦게 끝난 공고도 다시 보도록 수집 시각이 아니라 고친 시각으로 센다
    private static List<NewPosting> olderThanRetryPeriod(List<NewPosting> postings, LocalDateTime now) {
        LocalDateTime limit = now.minus(RETRY_PERIOD);
        return postings.stream()
                .filter(posting -> posting.updatedAt().isBefore(limit))
                .toList();
    }

    /** 알림 저장과 알린 시각 기록이 함께 남거나 함께 취소된다. */
    private void notify(long userId, List<Long> postingIds) {
        Integer sent = transaction.execute(tx -> {
            // 직무, 연차, 기술을 다 채운 회원에게만 보낸다
            if (!writer.lockUser(userId) || !careerProfiles.isFilled(userId)) {
                return 0;
            }
            List<Candidate> found = notices.findCandidates(userId, postingIds, LocalDate.now(clock));
            if (found.isEmpty()) {
                return 0;
            }
            events.publishEvent(new PostingsRecommended(
                    userId,
                    found.size(),
                    found.stream().map(Candidate::companyName).distinct().toList()));
            notices.markNotified(
                    userId, found.stream().map(Candidate::postingId).toList(), now());
            return found.size();
        });
        // 커밋된 것만 센다
        if (sent > 0) {
            metrics.noticeSent(sent);
        }
    }

    private LocalDateTime now() {
        return LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
