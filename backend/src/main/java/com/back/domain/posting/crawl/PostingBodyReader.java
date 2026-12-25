package com.back.domain.posting.crawl;

import com.back.domain.posting.crawl.CrawlException.Reason;
import com.back.domain.posting.crawl.CrawlMetrics.BodyResult;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 수집한 공고의 원문을 다시 읽는다. 수집과 같은 규칙(켠 수집기, 연락처, 차단 회사, robots.txt, 요청 간격)을 지킨다. 읽은 글은 돌려줄
 * 뿐 저장하지 않고, 로그에도 오류 종류만 남긴다.
 *
 * <p>읽지 못하는 공고를 계속 요청하지 않도록 Redis 에 실패를 세고, 사이트가 막거나 robots.txt 가 거절하면 그 수집기를 하루 쉰다. 호출 한도가 있는 수집기는 하루에 읽는
 * 횟수도 센다.
 */
@Slf4j
@Component
public class PostingBodyReader {

    private static final Duration PAUSE = Duration.ofHours(24);
    private static final int MAX_FAILURES = 3;

    private final List<PostingCollector> collectors;
    private final CrawlProperties properties;
    private final PageFetcher fetcher;
    private final RequestThrottle throttle;
    private final StringRedisTemplate redis;

    private final Clock clock;
    private final CrawlMetrics metrics;

    public PostingBodyReader(
            List<PostingCollector> collectors,
            CrawlProperties properties,
            PageFetcher fetcher,
            RequestThrottle throttle,
            StringRedisTemplate redis,
            Clock clock,
            CrawlMetrics metrics) {
        this.collectors = List.copyOf(collectors);
        this.properties = properties;
        this.fetcher = fetcher;
        this.throttle = throttle;
        this.redis = redis;
        this.clock = clock;
        this.metrics = metrics;
    }

    /** 세 번 읽지 못해 더 읽지 않는 공고인지. 순서를 기다리거나 수집기가 쉬는 것은 세지 않는다. */
    public boolean gaveUp(long postingId) {
        return tooMany(redis.opsForValue().get(failuresKey(postingId)));
    }

    /** 원문을 읽는 법이 없는 수집기의 원문 주소 앞부분. */
    public Set<String> unreadablePrefixes() {
        return collectors.stream()
                .filter(collector -> !collector.readsBody())
                .map(PostingCollector::urlPrefix)
                .collect(Collectors.toSet());
    }

    /** 사이트가 막아 쉬고 있는 수집기의 원문 주소 앞부분. */
    public Set<String> pausedPrefixes() {
        return collectors.stream()
                .filter(collector -> redis.hasKey(pausedKey(collector)))
                .map(PostingCollector::urlPrefix)
                .collect(Collectors.toSet());
    }

    private static String pausedKey(PostingCollector collector) {
        return "requirement:blocked:" + collector.key();
    }

    private static String failuresKey(long postingId) {
        return "requirement:read-failed:" + postingId;
    }

    /** 이 주소를 읽는 수집기의 오늘 읽기 한도가 다 찼는지. */
    public boolean exhausted(String sourceUrl) {
        PostingCollector collector = collectorOf(sourceUrl);
        if (collector == null || collector.dailyBodyReads() == Integer.MAX_VALUE) {
            return false;
        }
        String reads = redis.opsForValue().get(readsKey(collector));
        return reads != null && Long.parseLong(reads) >= collector.dailyBodyReads();
    }

    /** 오늘 읽기 한도가 다 찬 수집기의 원문 주소 앞부분. */
    public Set<String> exhaustedPrefixes() {
        return collectors.stream()
                .map(PostingCollector::urlPrefix)
                .filter(this::exhausted)
                .collect(Collectors.toSet());
    }

    private PostingCollector collectorOf(String sourceUrl) {
        return collectors.stream()
                .filter(candidate -> sourceUrl.startsWith(candidate.urlPrefix()))
                .filter(candidate -> properties.isEnabled(candidate.key()))
                .findFirst()
                .orElse(null);
    }

    private String readsKey(PostingCollector collector) {
        return "requirement:body-reads:" + collector.key() + ":" + LocalDate.now(clock);
    }

    public Optional<String> read(long postingId, String sourceUrl, String companyName) {
        if (properties.contact().isBlank() || properties.isBlocked(companyName)) {
            return Optional.empty();
        }
        PostingCollector collector = collectorOf(sourceUrl);
        String failures = failuresKey(postingId);
        if (collector == null
                || redis.hasKey(pausedKey(collector))
                || !collector.ready()
                || tooMany(redis.opsForValue().get(failures))
                || !takeDailyRead(collector)) {
            return Optional.empty();
        }
        try {
            CrawlSession session =
                    new CrawlSession(fetcher, throttle, collector.hosts(), collector.apiHosts(), properties.contact());
            Optional<String> read = collector
                    .readBody(session, sourceUrl)
                    .filter(body -> !body.isBlank() || collector.bodyMayBeEmpty());
            if (read.isPresent()) {
                metrics.bodyRead(collector.key(), read.get().isBlank() ? BodyResult.EMPTY : BodyResult.SUCCESS);
                return read;
            }
        } catch (CrawlException e) {
            if (e.reason() == Reason.BLOCKED || e.reason() == Reason.ROBOTS) {
                redis.opsForValue().set(pausedKey(collector), "1", PAUSE);
            }
            log.warn("원문을 읽지 못함 collector={} {}", collector.key(), e.getMessage());
        } catch (RuntimeException e) {
            // 읽다 난 예외의 메시지에는 본문 조각이 섞일 수 있어 종류만 남긴다.
            log.warn(
                    "원문을 읽지 못함 collector={} error={}",
                    collector.key(),
                    e.getClass().getName());
        }
        metrics.bodyRead(collector.key(), BodyResult.FAILED);
        redis.opsForValue().increment(failures);
        redis.expire(failures, PAUSE);
        return Optional.empty();
    }

    private boolean takeDailyRead(PostingCollector collector) {
        if (collector.dailyBodyReads() == Integer.MAX_VALUE) {
            return true;
        }
        String key = readsKey(collector);
        Long reads = redis.opsForValue().increment(key);
        redis.expire(key, Duration.ofDays(2));
        return reads <= collector.dailyBodyReads();
    }

    private static boolean tooMany(String failures) {
        return failures != null && Integer.parseInt(failures) >= MAX_FAILURES;
    }
}
