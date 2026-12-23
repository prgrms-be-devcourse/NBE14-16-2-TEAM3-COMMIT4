package com.back.domain.posting.crawl;

import com.back.domain.posting.crawl.CrawlException.Reason;
import com.back.domain.posting.crawl.PageFetcher.FetchedPage;
import crawlercommons.robots.BaseRobotRules;
import crawlercommons.robots.SimpleRobotRules;
import crawlercommons.robots.SimpleRobotRulesParser;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 수집기 하나의 한 번 실행에서 밖으로 나가는 통로.
 *
 * <p>https 와 수집기가 적은 호스트만 요청하고, robots.txt 를 확인하고, 간격을 지킨다. robots.txt 는 실행마다 호스트별로 한 번 읽는다.
 */
public class CrawlSession {

    static final String ROBOT_NAME = "seoryupitbot";

    private static final int MAX_REDIRECTS = 3;

    private final PageFetcher fetcher;
    private final RequestThrottle throttle;
    private final Set<String> hosts;
    private final Duration interval;
    private final String userAgent;
    private final Map<String, BaseRobotRules> robots = new HashMap<>();

    CrawlSession(PageFetcher fetcher, RequestThrottle throttle, Set<String> hosts, Duration interval, String contact) {
        this.fetcher = fetcher;
        this.throttle = throttle;
        this.hosts = Set.copyOf(hosts);
        this.interval = interval;
        this.userAgent = "SeoryupitBot (+" + contact + ")";
    }

    public Page get(URI uri) {
        URI current = uri;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            requireAllowedAddress(current);
            BaseRobotRules rules = rulesFor(current);
            if (!rules.isAllowed(current.toString())) {
                throw new CrawlException(Reason.ROBOTS, "robots.txt 가 막음: " + describe(current));
            }
            FetchedPage page = request(current, delayOf(rules));
            if (page.status() == 200) {
                return new Page(current, page.contentType(), page.body());
            }
            if (!isRedirect(page)) {
                throw failure(current, page.status());
            }
            current = current.resolve(page.location());
        }
        throw new CrawlException(Reason.REQUEST, "넘기는 응답이 너무 많음: " + describe(uri));
    }

    private BaseRobotRules rulesFor(URI uri) {
        return robots.computeIfAbsent(uri.getHost(), host -> readRobots(uri.resolve("/robots.txt")));
    }

    /**
     * robots.txt 를 읽지 못하면 모으지 않는다. 파일이 없는 곳(404)도 오너 결정이 나올 때까지 같게 본다. 같은 호스트 안에서
     * 넘기는 것만 따라간다.
     */
    private BaseRobotRules readRobots(URI uri) {
        URI current = uri;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            requireAllowedAddress(current);
            FetchedPage page = request(current, interval);
            if (page.status() == 200
                    && !page.contentType().toLowerCase(Locale.ROOT).contains("text/html")) {
                return new SimpleRobotRulesParser()
                        .parseContent(current.toString(), page.body(), page.contentType(), List.of(ROBOT_NAME));
            }
            if (page.status() == 429 || page.status() == 403) {
                throw failure(current, page.status());
            }
            if (!isRedirect(page)
                    || !uri.getHost().equals(current.resolve(page.location()).getHost())) {
                break;
            }
            current = current.resolve(page.location());
        }
        return new SimpleRobotRules(SimpleRobotRules.RobotRulesMode.ALLOW_NONE);
    }

    private Duration delayOf(BaseRobotRules rules) {
        Duration asked = Duration.ofMillis(Math.max(0, rules.getCrawlDelay()));
        return asked.compareTo(interval) > 0 ? asked : interval;
    }

    private FetchedPage request(URI uri, Duration delay) {
        try {
            throttle.await(uri.getHost(), delay);
            return fetcher.fetch(uri, userAgent);
        } catch (IOException e) {
            throw new CrawlException(Reason.REQUEST, "요청 실패: " + describe(uri));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CrawlException(Reason.REQUEST, "요청이 중단됨: " + describe(uri));
        }
    }

    private void requireAllowedAddress(URI uri) {
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || !hosts.contains(uri.getHost())) {
            throw new CrawlException(Reason.REQUEST, "요청할 수 없는 주소: " + describe(uri));
        }
    }

    private static boolean isRedirect(FetchedPage page) {
        return page.status() >= 300 && page.status() < 400 && page.location() != null;
    }

    private static CrawlException failure(URI uri, int status) {
        Reason reason = status == 403 || status == 429 ? Reason.BLOCKED : Reason.REQUEST;
        return new CrawlException(reason, "상태 " + status + ": " + describe(uri));
    }

    /** 로그에 남길 주소. API 키가 붙을 수 있어 물음표 뒤는 뺀다. */
    private static String describe(URI uri) {
        return uri.getScheme() + "://" + uri.getHost() + uri.getPath();
    }
}
