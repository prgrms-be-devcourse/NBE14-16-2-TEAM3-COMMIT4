package com.back.domain.posting.crawl;

import com.back.domain.posting.crawl.CrawlException.Reason;
import com.back.domain.posting.crawl.CrawlMetrics.PostingResult;
import com.back.domain.posting.crawl.CrawlMetrics.RunOutcome;
import com.back.domain.posting.crawl.CrawlMetrics.SkipReason;
import com.back.domain.posting.crawl.PostingCollector.PostingTask;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 켜진 수집기를 차례로 돌린다. 공고 하나, 수집기 하나가 실패해도 나머지는 계속한다.
 *
 * <p>로그에는 수집기 이름, 주소, 상태 코드, 오류 종류만 남긴다. 다른 예외의 메시지와 스택은 본문 조각을 담을 수 있어 남기지 않는다.
 */
@Slf4j
@Component
public class CrawlRunner implements ApplicationRunner {

    private static final String ALL = "all";
    static final int MAX_POSTINGS_PER_RUN = 100;

    private final Map<String, PostingCollector> collectors;
    private final CrawlProperties properties;
    private final PageFetcher fetcher;
    private final RequestThrottle throttle;
    private final PostingSaver saver;
    private final PostingCloser closer;
    private final PostingChangeNotifier notifier;
    private final CrawlMetrics metrics;
    // 주소 앞부분이 비었거나 겹쳐 사라진 공고를 마감하지 않는 수집기 이름
    private final Set<String> unsafePrefixes;
    // 켤 때 한 번 실행과 예약 실행이 겹치지 않게 한다.
    private final AtomicBoolean running = new AtomicBoolean();

    public CrawlRunner(
            List<PostingCollector> collectors,
            CrawlProperties properties,
            PageFetcher fetcher,
            RequestThrottle throttle,
            PostingSaver saver,
            PostingCloser closer,
            PostingChangeNotifier notifier,
            CrawlMetrics metrics) {
        // 이름이 겹치면 여기서 멈춘다.
        this.collectors = collectors.stream().collect(Collectors.toMap(PostingCollector::key, Function.identity()));
        this.properties = properties;
        this.fetcher = fetcher;
        this.throttle = throttle;
        this.saver = saver;
        this.closer = closer;
        this.notifier = notifier;
        this.metrics = metrics;
        this.unsafePrefixes = unsafePrefixes(this.collectors);
        this.collectors.keySet().stream().filter(properties::isEnabled).forEach(metrics::prepare);
    }

    /**
     * 꺼진 수집기까지 모두 본다. 앞부분이 겹치면 남의 공고를 마감할 수 있다. 수집기 하나의 실수로 서버가 멈추지 않게 마감만 건너뛴다.
     */
    private static Set<String> unsafePrefixes(Map<String, PostingCollector> collectors) {
        Map<String, String> prefixes = new TreeMap<>();
        collectors.forEach((key, collector) -> prefixes.put(key, prefixOf(collector)));
        Set<String> unsafe = prefixes.entrySet().stream()
                .filter(own -> own.getValue().isEmpty()
                        || prefixes.entrySet().stream()
                                .anyMatch(other -> !other.getKey().equals(own.getKey())
                                        && overlaps(own.getValue(), other.getValue())))
                .map(Map.Entry::getKey)
                .collect(Collectors.toCollection(TreeSet::new));
        if (!unsafe.isEmpty()) {
            log.warn("주소 앞부분이 비었거나 서로 겹쳐 사라진 공고를 마감하지 않음 collectors={}", unsafe);
        }
        return unsafe;
    }

    /** DB 처럼 대소문자를 구분하지 않고 비교하게 소문자로 바꾼다. 읽지 못하면 빈 값으로 본다. */
    private static String prefixOf(PostingCollector collector) {
        try {
            String prefix = collector.urlPrefix();
            return prefix == null ? "" : prefix.strip().toLowerCase(Locale.ROOT);
        } catch (RuntimeException e) {
            return "";
        }
    }

    private static boolean overlaps(String first, String second) {
        return !second.isEmpty() && (first.startsWith(second) || second.startsWith(first));
    }

    @Override
    public void run(ApplicationArguments args) {
        String target = properties.runOnce().strip();
        if (!target.isEmpty()) {
            run(target);
            // 예약을 놓쳐 손으로 보충할 때도 마감일이 지난 공고가 열려 있지 않게 한다.
            closeExpired();
        }
    }

    private void closeExpired() {
        try {
            closer.closeExpired();
        } catch (RuntimeException e) {
            log.warn("마감 처리 실패 error={}", e.getClass().getName());
        }
    }

    /**
     * 고른 수집기를 지금 돌린다.
     *
     * @param target 수집기 이름 또는 all. 꺼진 수집기는 이름을 적어도 돌지 않는다.
     */
    public void run(String target) {
        if (properties.contact().isBlank()) {
            log.error("수집하지 않음: app.crawl.contact(CRAWL_CONTACT) 가 비어 있습니다.");
            return;
        }
        List<PostingCollector> selected = collectors.values().stream()
                .filter(collector -> ALL.equals(target) || collector.key().equals(target))
                .filter(collector -> properties.isEnabled(collector.key()))
                .filter(this::isReady)
                .sorted((a, b) -> a.key().compareTo(b.key()))
                .toList();
        if (selected.isEmpty()) {
            log.warn("돌릴 수집기가 없습니다. target={}", target);
        }
        if (!running.compareAndSet(false, true)) {
            log.warn("이미 수집 중이라 건너뜀. target={}", target);
            return;
        }
        try {
            selected.forEach(this::runOne);
        } finally {
            running.set(false);
        }
    }

    private boolean isReady(PostingCollector collector) {
        if (collector.ready()) {
            return true;
        }
        log.warn("필요한 설정(API 키)이 없어 돌지 않음 collector={}", collector.key());
        return false;
    }

    private void runOne(PostingCollector collector) {
        String key = collector.key();
        long start = System.nanoTime();
        RunOutcome outcome;
        try {
            outcome = collect(collector);
        } catch (CrawlException e) {
            log.warn("수집 중단 collector={} {}", key, e.getMessage());
            metrics.removalSkipped(key, SkipReason.ERROR);
            outcome = e.reason() == Reason.REQUEST ? RunOutcome.FAILED : RunOutcome.BLOCKED;
        } catch (RuntimeException e) {
            log.warn("수집 실패 collector={} error={}", key, e.getClass().getName());
            metrics.removalSkipped(key, SkipReason.ERROR);
            outcome = RunOutcome.FAILED;
        }
        Duration duration = Duration.ofNanos(System.nanoTime() - start);
        metrics.run(key, outcome, duration);
        log.info("수집 끝 collector={} outcome={} millis={}", key, outcome, duration.toMillis());
    }

    /** 마감 처리가 실패해도 수집 결과는 바뀌지 않는다. */
    private void closeMissing(PostingCollector collector, Set<String> seen) {
        String key = collector.key();
        try {
            metrics.removed(key, closer.closeMissing(prefixOf(collector), seen));
        } catch (RuntimeException e) {
            log.warn("사라진 공고 마감 실패 collector={} error={}", key, e.getClass().getName());
            metrics.removalSkipped(key, SkipReason.ERROR);
        }
    }

    private RunOutcome collect(PostingCollector collector) {
        String key = collector.key();
        CrawlSession session =
                new CrawlSession(fetcher, throttle, collector.hosts(), collector.apiHosts(), properties.contact());
        List<PostingTask> tasks = collector.list(session);
        String prefix = prefixOf(collector);
        Set<String> seen = new HashSet<>();
        // 원문 링크를 모르는 공고가 하나라도 있으면 무엇이 사라졌는지 알 수 없다.
        boolean allSeen = true;
        int attempted = 0;
        int failed = 0;
        int limit = collector.maxPostings();
        for (PostingTask task : tasks) {
            if (attempted >= limit || Thread.currentThread().isInterrupted()) {
                break;
            }
            attempted++;
            try {
                CollectedPosting posting = task.read();
                metrics.posting(key, PostingResult.FETCHED);
                PostingSaver.Saved saved = saver.save(posting);
                if (saved.changedPostingId() != null) {
                    // 저장이 커밋된 뒤에 부른다.
                    notifier.notifyHolders(saved.changedPostingId());
                }
                metrics.posting(key, PostingResult.valueOf(saved.result().name()));
                if (saved.reopened()) {
                    metrics.posting(key, PostingResult.REOPENED);
                }
                Optional<String> url = PostingSaver.normalize(posting.sourceUrl())
                        .filter(value -> value.toLowerCase(Locale.ROOT).startsWith(prefix));
                url.ifPresent(seen::add);
                allSeen &= url.isPresent();
            } catch (CrawlException e) {
                if (e.reason() == Reason.BLOCKED) {
                    throw e;
                }
                failed++;
                metrics.posting(key, PostingResult.FAILED);
                log.warn("공고 하나 실패 collector={} {}", key, e.getMessage());
            } catch (RuntimeException e) {
                failed++;
                metrics.posting(key, PostingResult.FAILED);
                log.warn("공고 하나 실패 collector={} error={}", key, e.getClass().getName());
            }
        }
        if (tasks.isEmpty() && session.listed().isEmpty()) {
            metrics.removalSkipped(key, SkipReason.EMPTY_LIST);
        } else if (!allSeen || failed > 0 || attempted < tasks.size()) {
            metrics.removalSkipped(key, SkipReason.INCOMPLETE);
        } else if (unsafePrefixes.contains(key)) {
            metrics.removalSkipped(key, SkipReason.PREFIX_OVERLAP);
        } else {
            seen.addAll(session.listed());
            closeMissing(collector, seen);
        }
        // 모두 실패했으면 화면이 바뀌었을 가능성이 높으니 성공으로 세지 않는다.
        return attempted > 0 && failed == attempted ? RunOutcome.FAILED : RunOutcome.SUCCESS;
    }
}
