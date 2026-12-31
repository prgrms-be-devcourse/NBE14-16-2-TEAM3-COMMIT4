package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.domain.posting.crawl.CrawlException.Reason;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CrawlSessionTest {

    private static final URI LIST = URI.create("https://jobs.example/careers");

    private final FakeSite site = new FakeSite();
    private final List<Duration> sleeps = new ArrayList<>();
    private final RequestThrottle throttle = new RequestThrottle(() -> 0L, sleeps::add);

    private CrawlSession session() {
        return new CrawlSession(site, throttle, Set.of("jobs.example"), "team@jobs.example");
    }

    private void assertReason(URI uri, Reason reason) {
        assertThatThrownBy(() -> session().get(uri))
                .isInstanceOfSatisfying(
                        CrawlException.class, e -> assertThat(e.reason()).isEqualTo(reason));
    }

    @Test
    @DisplayName("POST 도 robots.txt 가 막으면 보내지 않고, 넘기는 응답은 따라가지 않는다")
    void postKeepsRulesAndFollowsNoRedirect() {
        assertThatThrownBy(() -> session().post(URI.create("https://jobs.example/private/1"), Map.of(), "{}"))
                .isInstanceOfSatisfying(
                        CrawlException.class, e -> assertThat(e.reason()).isEqualTo(Reason.ROBOTS));
        assertThat(site.postedBodies).isEmpty();

        site.put(LIST + " null ", 302, "text/plain", "https://jobs.example/other", "");
        assertThatThrownBy(() -> session().post(LIST, Map.of(), "{}"))
                .isInstanceOfSatisfying(
                        CrawlException.class, e -> assertThat(e.reason()).isEqualTo(Reason.REQUEST));
        assertThat(site.postedBodies).hasSize(1);
        assertThat(site.requested).doesNotContain("https://jobs.example/other");
    }

    @Test
    @DisplayName("머리글을 붙인 GET 도 호스트와 robots.txt 를 지키고, 넘기는 응답은 따라가지 않는다")
    void getWithHeadersKeepsRulesAndFollowsNoRedirect() {
        Map<String, String> headers = Map.of("prefix", "a.example");
        assertThatThrownBy(() -> session().get(URI.create("https://jobs.example/private/1"), headers))
                .isInstanceOfSatisfying(
                        CrawlException.class, e -> assertThat(e.reason()).isEqualTo(Reason.ROBOTS));
        assertThatThrownBy(() -> session().get(URI.create("https://other.example/1"), headers))
                .isInstanceOfSatisfying(
                        CrawlException.class, e -> assertThat(e.reason()).isEqualTo(Reason.REQUEST));

        site.put(LIST + " a.example", 302, "text/plain", "https://jobs.example/other", "");
        assertThatThrownBy(() -> session().get(LIST, headers))
                .isInstanceOfSatisfying(
                        CrawlException.class, e -> assertThat(e.reason()).isEqualTo(Reason.REQUEST));
        assertThat(site.requested).contains(LIST.toString()).doesNotContain("https://jobs.example/other");
    }

    @Test
    @DisplayName("robots.txt 를 먼저 한 번 읽고, 연락처를 밝히고, 요청마다 간격을 둔다")
    void readsRobotsFirstAndWaits() {
        site.html(LIST.toString(), "<p>ok</p>");
        CrawlSession session = session();

        session.get(LIST);
        session.get(LIST);

        assertThat(site.requested).containsExactly("https://jobs.example/robots.txt", LIST.toString(), LIST.toString());
        assertThat(site.userAgents).containsOnly("ChoichoijongBot (+team@jobs.example)");
        assertThat(sleeps).containsExactly(Duration.ofSeconds(3), Duration.ofSeconds(3));
    }

    @Test
    @DisplayName("robots.txt 의 Crawl-delay 가 더 길면 그만큼 기다린다")
    void honorsCrawlDelay() {
        site.robots("User-agent: *\nCrawl-delay: 10\nDisallow:\n");
        site.html(LIST.toString(), "<p>ok</p>");

        session().get(LIST);

        assertThat(sleeps).containsExactly(Duration.ofSeconds(10));
    }

    @Test
    @DisplayName("robots.txt 가 막은 곳은 요청하지 않는다")
    void respectsDisallow() {
        assertReason(URI.create("https://jobs.example/private/1"), Reason.ROBOTS);
        assertThat(site.requested).containsExactly("https://jobs.example/robots.txt");
    }

    @Test
    @DisplayName("우리 이름을 콕 집어 막아도 요청하지 않는다")
    void respectsDisallowForOurName() {
        site.robots("User-agent: ChoichoijongBot\nDisallow: /\n\nUser-agent: *\nDisallow:\n");

        assertReason(LIST, Reason.ROBOTS);
    }

    @Test
    @DisplayName("공식 API 로 적은 호스트는 robots.txt 를 읽지 않고 간격은 지킨다")
    void skipsRobotsForApiHost() {
        // 공공데이터포털처럼 robots.txt 를 400 으로 답하는 곳
        site.status("https://jobs.example/robots.txt", 400);
        site.html(LIST.toString(), "<p>ok</p>");
        CrawlSession session =
                new CrawlSession(site, throttle, Set.of("jobs.example"), Set.of("jobs.example"), "team@jobs.example");

        session.get(LIST);
        session.get(LIST);

        assertThat(site.requested).containsExactly(LIST.toString(), LIST.toString());
        assertThat(sleeps).containsExactly(Duration.ofSeconds(3));
    }

    @Test
    @DisplayName("API 로 적지 않은 호스트로 넘어가면 robots.txt 를 확인한다")
    void checksRobotsAfterRedirectFromApiHost() {
        URI api = URI.create("https://api.example/list");
        site.redirect(api.toString(), "https://jobs.example/private/1");
        CrawlSession session = new CrawlSession(
                site, throttle, Set.of("api.example", "jobs.example"), Set.of("api.example"), "team@jobs.example");

        assertThatThrownBy(() -> session.get(api))
                .isInstanceOfSatisfying(
                        CrawlException.class, e -> assertThat(e.reason()).isEqualTo(Reason.ROBOTS));
        assertThat(site.requested).containsExactly(api.toString(), "https://jobs.example/robots.txt");
    }

    @Test
    @DisplayName("robots.txt 가 없으면(404) 막지 않은 것으로 보고 모은다")
    void missingRobots() {
        site.status("https://jobs.example/robots.txt", 404);
        site.html(LIST.toString(), "<p>ok</p>");

        session().get(LIST);

        assertThat(site.requested).contains(LIST.toString());
    }

    @Test
    @DisplayName("robots.txt 가 오류이거나 HTML 이면 모으지 않는다")
    void unreadableRobots() {
        for (int status : new int[] {410, 500, 503}) {
            site.status("https://jobs.example/robots.txt", status);
            assertReason(LIST, Reason.ROBOTS);
        }
        site.html("https://jobs.example/robots.txt", "<html>없는 페이지</html>");
        assertReason(LIST, Reason.ROBOTS);
        assertThat(site.requested).doesNotContain(LIST.toString());
    }

    @Test
    @DisplayName("403 과 429 는 접속을 막은 것으로 본다")
    void blocked() {
        for (int status : new int[] {403, 429}) {
            site.status(LIST.toString(), status);
            assertReason(LIST, Reason.BLOCKED);
        }
    }

    @Test
    @DisplayName("https 가 아니거나 적어 두지 않은 호스트는 요청하지 않고, 그리로 넘기는 것도 따라가지 않는다")
    void onlyDeclaredHosts() {
        assertReason(URI.create("http://jobs.example/careers"), Reason.REQUEST);
        assertReason(URI.create("https://other.example/careers"), Reason.REQUEST);
        site.redirect(LIST.toString(), "https://other.example/careers");

        assertReason(LIST, Reason.REQUEST);

        assertThat(site.requested).noneMatch(url -> url.contains("other.example"));
    }

    @Test
    @DisplayName("같은 호스트 안에서 넘기면 robots.txt 를 다시 확인하고 따라간다")
    void redirectIsCheckedAgain() {
        site.redirect(LIST.toString(), "/private/careers");

        assertReason(LIST, Reason.ROBOTS);
    }

    @Test
    @DisplayName("수집기가 달라도 같은 호스트에는 앞 응답을 받은 뒤에 요청한다")
    void oneRequestPerHostAtATime() throws Exception {
        AtomicInteger running = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        RequestThrottle shared = new RequestThrottle();
        RequestThrottle.Request<Integer> slow = () -> {
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            Thread.sleep(100);
            return running.decrementAndGet();
        };

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> results = executor.invokeAll(List.of(
                    () -> shared.execute("jobs.example", Duration.ZERO, slow),
                    () -> shared.execute("jobs.example", Duration.ZERO, slow)));
            for (Future<Integer> result : results) {
                result.get();
            }
        }

        assertThat(most).hasValue(1);
    }

    @Test
    @DisplayName("CrawlException 은 글을 받는 생성자가 없어 페이지 내용이 메시지에 섞일 수 없다")
    void exceptionTakesNoText() {
        assertThat(CrawlException.class.getDeclaredConstructors())
                .allSatisfy(constructor ->
                        assertThat(constructor.getParameterTypes()).doesNotContain(String.class, Throwable.class));
    }

    @Test
    @DisplayName("오류 메시지에 물음표 뒤(키가 붙을 수 있다)를 남기지 않는다")
    void hidesQuery() {
        assertThatThrownBy(() -> session().get(URI.create("https://jobs.example/api?access-key=secret")))
                .hasMessage("REQUEST https://jobs.example/api status=404");
    }
}
