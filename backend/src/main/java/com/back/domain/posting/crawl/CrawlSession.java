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
    // 같은 호스트에 요청하는 최소 간격
    private static final Duration INTERVAL = Duration.ofSeconds(3);

    private final PageFetcher fetcher;
    private final RequestThrottle throttle;
    private final Set<String> hosts;
    private final String userAgent;
    private final Map<String, BaseRobotRules> robots = new HashMap<>();

    CrawlSession(PageFetcher fetcher, RequestThrottle throttle, Set<String> hosts, String contact) {
        this.fetcher = fetcher;
        this.throttle = throttle;
        this.hosts = Set.copyOf(hosts);
        this.userAgent = "SeoryupitBot (+" + contact + ")";
    }

    public Page get(URI uri) {
        URI current = uri;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            requireAllowedAddress(current);
            BaseRobotRules rules = rulesFor(current);
            if (!rules.isAllowed(current.toString())) {
                throw new CrawlException(Reason.ROBOTS, current);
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
        throw new CrawlException(Reason.REQUEST, uri);
    }

    private BaseRobotRules rulesFor(URI uri) {
        return robots.computeIfAbsent(uri.getHost(), host -> readRobots(uri.resolve("/robots.txt")));
    }

    /**
     * 파일이 없는 곳(404)은 막지 않은 것으로 본다. 그 밖에 robots.txt 를 읽지 못하면 모으지 않는다. 같은 호스트 안에서 넘기는 것만
     * 따라간다.
     */
    private BaseRobotRules readRobots(URI uri) {
        URI current = uri;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            requireAllowedAddress(current);
            FetchedPage page = request(current, INTERVAL);
            if (page.status() == 200
                    && !page.contentType().toLowerCase(Locale.ROOT).contains("text/html")) {
                return new SimpleRobotRulesParser()
                        .parseContent(current.toString(), page.body(), page.contentType(), List.of(ROBOT_NAME));
            }
            if (page.status() == 404) {
                return new SimpleRobotRules(SimpleRobotRules.RobotRulesMode.ALLOW_ALL);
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
        return asked.compareTo(INTERVAL) > 0 ? asked : INTERVAL;
    }

    private FetchedPage request(URI uri, Duration delay) {
        try {
            return throttle.execute(uri.getHost(), delay, () -> fetcher.fetch(uri, userAgent));
        } catch (IOException e) {
            throw new CrawlException(Reason.REQUEST, uri);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CrawlException(Reason.REQUEST, uri);
        }
    }

    private void requireAllowedAddress(URI uri) {
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || !hosts.contains(uri.getHost())) {
            throw new CrawlException(Reason.REQUEST, uri);
        }
    }

    private static boolean isRedirect(FetchedPage page) {
        return page.status() >= 300 && page.status() < 400 && page.location() != null;
    }

    private static CrawlException failure(URI uri, int status) {
        Reason reason = status == 403 || status == 429 ? Reason.BLOCKED : Reason.REQUEST;
        return new CrawlException(reason, uri, status);
    }
}
