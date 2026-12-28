package com.back.domain.recommendation.service;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 추천 계산 숫자. 이름표는 정해진 결과 값과 범위뿐이다. 회원, 공고, 내용은 넣지 않는다. */
@Slf4j
@Component
@RequiredArgsConstructor
public class RecommendationMetrics {

    private final MeterRegistry registry;

    /** 회원과 공고 한 쌍의 결과. 점수가 없으면 그 이유가 결과 값이다. */
    void result(RecommendationStatus status) {
        record(() -> registry.counter(
                        "recommendation.scores", "result", status.name().toLowerCase(Locale.ROOT))
                .increment());
    }

    /** 다시 해도 계산하지 못한 공고 수. */
    void failed(int postings) {
        record(() ->
                registry.counter("recommendation.scores", "result", "failed").increment(postings));
    }

    /** 회원 한 명의 전체 계산. 묶음이 하나라도 실패하면 failed 다. */
    void user(boolean success) {
        record(() -> registry.counter("recommendation.users", "result", success ? "success" : "failed")
                .increment());
    }

    /** scope 는 user(회원 한 명의 전체 공고) 또는 posting(공고 하나의 전체 회원). */
    void duration(String scope, long startedNanos) {
        record(() -> registry.timer("recommendation.duration", "scope", scope)
                .record(Duration.ofNanos(System.nanoTime() - startedNanos)));
    }

    /** 아침 알림을 보낸 회원 하나와 그 알림에 담은 공고 수. */
    void noticeSent(int postings) {
        record(() -> {
            registry.counter("recommendation.notice.users", "result", "sent").increment();
            registry.counter("recommendation.notice.postings").increment(postings);
        });
    }

    /** 아침 알림을 보내지 못한 회원 수. */
    void noticeFailed() {
        record(() -> registry.counter("recommendation.notice.users", "result", "failed")
                .increment());
    }

    /** 숫자를 남기지 못해도 계산 결과는 바뀌지 않는다. */
    private static void record(Runnable metric) {
        try {
            metric.run();
        } catch (RuntimeException e) {
            log.warn("숫자 남기기 실패 error={}", e.getClass().getName());
        }
    }
}
