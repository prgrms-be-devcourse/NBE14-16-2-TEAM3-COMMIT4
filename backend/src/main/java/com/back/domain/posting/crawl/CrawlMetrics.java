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

    /** 사라진 공고를 판단하지 않은 이유. */
    public enum SkipReason {
        /** 담을 공고가 없는데 빈 목록인지 알 수 없음 */
        EMPTY_LIST,
        /** 공고 실패, 상한, 중간에 멈춤, 주소 앞부분 밖의 링크로 다 알지 못함 */
        INCOMPLETE,
        /** 수집기의 주소 앞부분이 비었거나 겹침 */
        PREFIX_OVERLAP,
        /** 접속 막힘이나 오류로 수집 또는 마감 처리가 멈춤 */
        ERROR
    }

    /** 요건을 정리하려고 원문 하나를 읽은 결과. */
    public enum BodyResult {
        SUCCESS,
        /** 읽었지만 글이 없음 */
        EMPTY,
        FAILED
    }

    private final MeterRegistry registry;
    private final Map<String, AtomicLong> lastSuccess = new ConcurrentHashMap<>();

    /**
     * 켜진 수집기의 숫자를 0 으로 만들어 둔다. 그래야 아직 돌지 않은 수집기가 상황판에 보이고, 첫 회차가 Grafana 의 "늘어난 수"에서 빠지지
     * 않는다. 마지막 성공 시각은 성공하기 전에는 만들지 않는다.
     */
    public void prepare(String collector) {
        record(() -> {
            for (PostingResult result : PostingResult.values()) {
                registry.counter("crawl.postings", "collector", collector, "result", tag(result));
            }
            for (RunOutcome outcome : RunOutcome.values()) {
                registry.counter("crawl.runs", "collector", collector, "outcome", tag(outcome));
            }
            for (SkipReason reason : SkipReason.values()) {
                registry.counter("crawl.removal.skipped", "collector", collector, "reason", tag(reason));
            }
            registry.timer("crawl.run.duration", "collector", collector);
            for (BodyResult result : BodyResult.values()) {
                registry.counter("requirement.body.read", "collector", collector, "result", tag(result));
            }
        });
    }

    public void posting(String collector, PostingResult result) {
        record(() -> registry.counter("crawl.postings", "collector", collector, "result", tag(result))
                .increment());
    }

    public void removed(String collector, int count) {
        record(() -> registry.counter("crawl.postings", "collector", collector, "result", tag(PostingResult.REMOVED))
                .increment(count));
    }

    /** 사라진 공고를 판단하지 않은 회차. */
    public void removalSkipped(String collector, SkipReason reason) {
        record(() -> registry.counter("crawl.removal.skipped", "collector", collector, "reason", tag(reason))
                .increment());
    }

    public void bodyRead(String collector, BodyResult result) {
        record(() -> registry.counter("requirement.body.read", "collector", collector, "result", tag(result))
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
