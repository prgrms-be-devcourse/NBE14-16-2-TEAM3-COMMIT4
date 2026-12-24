package com.back.domain.posting.crawl;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** 수집 숫자. 이름표는 설정에 적는 수집기 이름과 정해진 결과 값뿐이다. 공고, 주소, 회사 값은 넣지 않는다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class CrawlMetrics {

    public enum PostingResult {
        FETCHED,
        CREATED,
        UPDATED,
        DUPLICATE,
        SKIPPED,
        FAILED,
        REMOVED,
        REOPENED
    }

    public enum RunOutcome {
        SUCCESS,
        FAILED,
        BLOCKED
    }

    private final MeterRegistry registry;
    private final Map<String, AtomicLong> lastSuccess = new ConcurrentHashMap<>();

    public void posting(String collector, PostingResult result) {
        record(() -> registry.counter("crawl.postings", "collector", collector, "result", tag(result))
                .increment());
    }

    public void removed(String collector, int count) {
        record(() -> registry.counter("crawl.postings", "collector", collector, "result", tag(PostingResult.REMOVED))
                .increment(count));
    }

    /** 목록을 다 읽지 못해 사라진 공고를 판단하지 않은 회차. */
    public void removalSkipped(String collector) {
        record(() -> registry.counter("crawl.removal.skipped", "collector", collector)
                .increment());
    }

    /** 마감일이 지나 닫은 수. */
    public void expired(int count) {
        record(() -> registry.counter("crawl.expired").increment(count));
    }

    public void run(String collector, RunOutcome outcome, Duration duration) {
        record(() -> recordRun(collector, outcome, duration));
    }

    /** 숫자를 남기지 못해도 수집 결과는 바뀌지 않는다. */
    private static void record(Runnable metric) {
        try {
            metric.run();
        } catch (RuntimeException e) {
            log.warn("숫자 남기기 실패 error={}", e.getClass().getName());
        }
    }

    private void recordRun(String collector, RunOutcome outcome, Duration duration) {
        registry.counter("crawl.runs", "collector", collector, "outcome", tag(outcome))
                .increment();
        registry.timer("crawl.run.duration", "collector", collector).record(duration);
        if (outcome == RunOutcome.SUCCESS) {
            // 한 번도 성공하지 않은 수집기는 값이 없어야 상황판에서 "아직 돌지 않음"으로 보인다.
            lastSuccess
                    .computeIfAbsent(
                            collector,
                            key -> registry.gauge(
                                    "crawl.last.success.timestamp",
                                    List.of(Tag.of("collector", key)),
                                    new AtomicLong()))
                    .set(Instant.now().getEpochSecond());
        }
    }

    private static String tag(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }
}
