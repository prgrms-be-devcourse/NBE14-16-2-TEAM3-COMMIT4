package com.back.domain.posting.crawl;

import com.back.domain.posting.crawl.CrawlException.Reason;
import com.back.domain.posting.crawl.PageFetcher.FetchedPage;
import crawlercommons.robots.BaseRobotRules;
import crawlercommons.robots.SimpleRobotRules;
import crawlercommons.robots.SimpleRobotRulesParser;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 수집기 하나의 한 번 실행에서 밖으로 나가는 통로.
 *
 * <p>https 와 수집기가 적은 호스트만 요청하고, robots.txt 를 확인하고(공식 API 로 적은 호스트는 빼고), 간격을 지킨다. robots.txt 는 실행마다 호스트별로 한 번 읽는다.
 */
public class CrawlSession {

    static final String ROBOT_NAME = "choichoijongbot";

    private static final int MAX_REDIRECTS = 3;
    // 같은 호스트에 요청하는 최소 간격
    private static final Duration INTERVAL = Duration.ofSeconds(3);

    private final PageFetcher fetcher;
    private final RequestThrottle throttle;
    private final Predicate<URI> allowed;
    private final Set<String> apiHosts;
    private final String userAgent;
    private final Map<String, BaseRobotRules> robots = new HashMap<>();
    private final Set<String> listed = new HashSet<>();

    CrawlSession(PageFetcher fetcher, RequestThrottle throttle, Set<String> hosts, String contact) {
        this(fetcher, throttle, hosts, Set.of(), contact);
    }

    /** @param apiHosts 키를 받아 쓰는 공식 API 호스트. 활용 신청이 허락이라 robots.txt 를 읽지 않는다 */
    CrawlSession(
            PageFetcher fetcher, RequestThrottle throttle, Set<String> hosts, Set<String> apiHosts, String contact) {
        this(fetcher, throttle, onlyHosts(Set.copyOf(hosts)), apiHosts, contact);
    }

    private CrawlSession(
            PageFetcher fetcher,
            RequestThrottle throttle,
            Predicate<URI> allowed,
            Set<String> apiHosts,
            String contact) {
        this.fetcher = fetcher;
        this.throttle = throttle;
        this.allowed = allowed;
        this.apiHosts = Set.copyOf(apiHosts);
        this.userAgent = "ChoichoijongBot (+" + contact + ")";
    }

    /** 사용자가 넣은 주소용. 호스트 목록 대신 바깥 주소인지를 요청마다 본다. robots.txt 와 넘김도 같다. */
    static CrawlSession forUserUrl(
            PageFetcher fetcher, RequestThrottle throttle, Predicate<URI> allowed, String contact) {
        return new CrawlSession(fetcher, throttle, allowed, Set.of(), contact);
    }

    /** 온전히 읽은 회사 목록의 원문 링크를 걸러 낸 공고까지 적는다. 여기 있는 공고는 담지 않았어도 마감하지 않는다. */
    void addListed(Collection<String> urls) {
        listed.addAll(urls);
    }

    Set<String> listed() {
        return listed;
    }

    public Page get(URI uri) {
        URI current = uri;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            requireAllowedAddress(current);
            FetchedPage page = request(current, checkRobots(current));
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

    /** 머리글을 붙여 읽는다. 머리글이 다른 곳으로 가지 않게 넘김은 따라가지 않는다. */
    Page get(URI uri, Map<String, String> headers) {
        return once(uri, () -> fetcher.fetch(uri, userAgent, headers));
    }

    /** JSON 글을 보내 읽는다. 보낸 글이 다른 곳으로 가지 않게 넘김은 따라가지 않는다. */
    Page post(URI uri, Map<String, String> headers, String json) {
        return once(uri, () -> fetcher.post(uri, userAgent, headers, json));
    }

    private Page once(URI uri, RequestThrottle.Request<FetchedPage> request) {
        requireAllowedAddress(uri);
        FetchedPage page = request(uri, checkRobots(uri), request);
        if (page.status() != 200) {
            throw failure(uri, page.status());
        }
        return new Page(uri, page.contentType(), page.body());
    }

    /** 요청해도 되는 주소인지 robots.txt 로 확인하고, 지킬 요청 간격을 돌려준다. */
    private Duration checkRobots(URI uri) {
        if (apiHosts.contains(uri.getHost())) {
            return INTERVAL;
        }
        BaseRobotRules rules = rulesFor(uri);
        if (!rules.isAllowed(uri.toString())) {
            throw new CrawlException(Reason.ROBOTS, uri);
        }
        return delayOf(rules);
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
        return request(uri, delay, () -> fetcher.fetch(uri, userAgent));
    }

    private FetchedPage request(URI uri, Duration delay, RequestThrottle.Request<FetchedPage> request) {
        try {
            return throttle.execute(uri.getHost(), delay, request);
        } catch (PageTooLargeException e) {
            throw CrawlException.tooLarge(uri);
        } catch (IOException e) {
            throw new CrawlException(Reason.REQUEST, uri);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CrawlException(Reason.REQUEST, uri);
        }
    }

    private void requireAllowedAddress(URI uri) {
        if (!allowed.test(uri)) {
            throw new CrawlException(Reason.REQUEST, uri);
        }
    }

    private static Predicate<URI> onlyHosts(Set<String> hosts) {
        return uri ->
                "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && hosts.contains(uri.getHost());
    }

    private static boolean isRedirect(FetchedPage page) {
        return page.status() >= 300 && page.status() < 400 && page.location() != null;
    }

    private static CrawlException failure(URI uri, int status) {
        Reason reason = status == 403 || status == 429 ? Reason.BLOCKED : Reason.REQUEST;
        return new CrawlException(reason, uri, status);
    }
}
