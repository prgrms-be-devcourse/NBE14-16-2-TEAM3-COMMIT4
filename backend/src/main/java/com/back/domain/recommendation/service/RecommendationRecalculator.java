package com.back.domain.recommendation.service;

import com.back.domain.recommendation.event.RecommendationStale;
import jakarta.annotation.PreDestroy;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 낡았다는 알림을 커밋 뒤에 받아 다시 계산한다. 바꾼 쪽의 응답이 기다리지 않게 전용 스레드에서 돈다. 공고 변경이 몰려도 회원 변경이 밀리지 않게 회원과
 * 공고의 스레드를 나눈다. 같은 회원을 두 스레드가 계산해도 회원 행 잠금으로 차례가 생기고 잠근 뒤에 읽는다. 서버가 그사이에 죽으면 빠지며, 새벽 계산이 메운다.
 */
@Slf4j
@Component
public class RecommendationRecalculator {

    private final RecommendationService service;
    private final ExecutorService users = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("recommendation-user").factory());
    private final ExecutorService postings = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("recommendation-posting").factory());
    private final Set<RecommendationStale> waiting = ConcurrentHashMap.newKeySet();

    public RecommendationRecalculator(RecommendationService service) {
        this.service = service;
    }

    @TransactionalEventListener
    void on(RecommendationStale stale) {
        if (waiting.add(stale)) {
            ExecutorService executor = stale instanceof RecommendationStale.Posting ? postings : users;
            executor.execute(() -> recalculate(stale));
        }
    }

    private void recalculate(RecommendationStale stale) {
        // 읽기 전에 지운다. 계산하는 사이에 또 바뀌면 다시 줄을 서야 한다
        waiting.remove(stale);
        try {
            switch (stale) {
                case RecommendationStale.User user -> service.calculateForUser(user.userId());
                case RecommendationStale.Posting posting -> service.calculateForPosting(posting.postingId());
                case RecommendationStale.Pair pair -> service.calculate(pair.userId(), pair.postingId());
            }
        } catch (RuntimeException e) {
            log.warn("추천 점수를 다시 계산하지 못함 {} error={}", stale, e.getClass().getName());
        }
    }

    @PreDestroy
    void shutdown() {
        users.shutdownNow();
        postings.shutdownNow();
    }
}
