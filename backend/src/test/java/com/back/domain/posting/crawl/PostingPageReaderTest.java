package com.back.domain.posting.crawl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PostingPageReaderTest {

    private static final String URL = "https://jobs.example/1";
    private static final String PAGE = "<meta property='og:title' content='백엔드 개발자'><main>주요업무 자격요건</main>";

    private final FakeSite site = new FakeSite();
    private final RequestThrottle throttle = new RequestThrottle(() -> 0L, duration -> {});
    private final ImportPolicy policy = new ImportPolicy(new PostingImportProperties(30, List.of()));

    @Test
    @DisplayName("robots.txt 를 확인하고 읽어 마지막 주소와 내용을 준다")
    void reads() {
        site.redirect(URL, "/2");
        site.html("https://jobs.example/2", PAGE);

        ReadPosting read = reader().read(URI.create(URL));

        assertThat(read.finalUri()).isEqualTo(URI.create("https://jobs.example/2"));
        assertThat(read.content().title()).isEqualTo("백엔드 개발자");
        assertThat(site.requested).first().isEqualTo("https://jobs.example/robots.txt");
    }

    @Test
    @DisplayName("안쪽 주소로 풀리는 이름은 한 번도 요청하지 않는다")
    void neverRequestsInternal() {
        assertFails("https://internal.example/1", ErrorCode.POSTING_NOT_FOUND);
        assertThat(site.requested).isEmpty();
    }

    @Test
    @DisplayName("페이지가 안쪽 주소로 넘기면 따라가지 않는다")
    void doesNotFollowInternalRedirect() {
        site.redirect(URL, "https://internal.example/admin");

        assertFails(URL, ErrorCode.POSTING_NOT_FOUND);
        assertThat(site.requested).noneMatch(requested -> requested.contains("internal"));
    }

    @Test
    @DisplayName("robots.txt 가 안쪽 주소로 넘겨도 따라가지 않는다")
    void doesNotFollowInternalRobots() {
        site.put("https://jobs.example/robots.txt", 302, "text/plain", "https://internal.example/robots.txt", "");

        assertThatThrownBy(() -> reader().read(URI.create(URL))).isInstanceOf(BusinessException.class);
        assertThat(site.requested).containsExactly("https://jobs.example/robots.txt");
    }

    @Test
    @DisplayName("열리지 않으면 POSTING_NOT_FOUND")
    void notFound() {
        site.status("https://jobs.example/gone", 410);
        site.status("https://jobs.example/broken", 500);

        assertFails("https://jobs.example/missing", ErrorCode.POSTING_NOT_FOUND);
        assertFails("https://jobs.example/gone", ErrorCode.POSTING_NOT_FOUND);
        assertFails("https://jobs.example/broken", ErrorCode.POSTING_NOT_FOUND);
    }

    @Test
    @DisplayName("막혔거나, 글이 아니거나, 제목이 없으면 POSTING_UNREADABLE")
    void unreadable() {
        site.html("https://jobs.example/private/1", PAGE);
        site.status("https://jobs.example/login", 401);
        site.status("https://jobs.example/forbidden", 403);
        site.put("https://jobs.example/file", 200, "application/pdf", null, PAGE);
        site.html("https://jobs.example/empty", "<body>제목 없음</body>");

        for (String path : List.of("private/1", "login", "forbidden", "file", "empty")) {
            assertFails("https://jobs.example/" + path, ErrorCode.POSTING_UNREADABLE);
        }
    }

    @Test
    @DisplayName("크기가 넘으면 POSTING_UNREADABLE")
    void tooLarge() {
        PageFetcher big = (uri, userAgent) -> {
            if (uri.getPath().equals("/robots.txt")) {
                return site.fetch(uri, userAgent);
            }
            throw new PageTooLargeException(new IOException());
        };

        assertThatThrownBy(() ->
                        reader(big, "team@jobs.example", Duration.ofSeconds(5)).read(URI.create(URL)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.POSTING_UNREADABLE));
    }

    @Test
    @DisplayName("전체 시간이 넘으면 끊고, POSTING_NOT_FOUND 에 다시 해 달라는 문구")
    void tooSlow() {
        PageFetcher slow = (uri, userAgent) -> {
            new CountDownLatch(1).await();
            throw new IOException();
        };

        assertThatThrownBy(() -> reader(slow, "team@jobs.example", Duration.ofMillis(100))
                        .read(URI.create(URL)))
                .hasMessage("지금은 읽는 데 오래 걸려요. 잠시 뒤에 다시 해 주세요.")
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.POSTING_NOT_FOUND));
    }

    @Test
    @DisplayName("연락처가 비어 있으면 요청하지 않는다")
    void needsContact() {
        assertThatThrownBy(() -> reader(site, "", Duration.ofSeconds(5)).read(URI.create(URL)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.POSTING_UNREADABLE));
        assertThat(site.requested).isEmpty();
    }

    @Test
    @DisplayName("정책이 막은 호스트는 요청하지 않고, 공고로 보지 않는 페이지는 POSTING_NOT_FOUND")
    void followsPolicy() {
        site.html(URL, PAGE);
        ImportPolicy strict = new ImportPolicy(new PostingImportProperties(30, List.of())) {
            @Override
            public boolean allowsHost(String host) {
                return !host.equals("blocked.example");
            }

            @Override
            public boolean isJobPosting(PageContent content) {
                return false;
            }
        };
        PostingPageReader reader = reader(site, "team@jobs.example", Duration.ofSeconds(5), strict);

        assertThatThrownBy(() -> reader.read(URI.create("https://blocked.example/1")))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.POSTING_UNREADABLE));
        assertThat(site.requested).isEmpty();
        assertThatThrownBy(() -> reader.read(URI.create(URL)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.POSTING_NOT_FOUND));
    }

    @Test
    @DisplayName("정책이 막은 호스트로 넘기면 그 호스트에는 요청하지 않는다")
    void doesNotRequestBlockedRedirect() {
        site.redirect(URL, "https://blocked.example/1");
        ImportPolicy strict = new ImportPolicy(new PostingImportProperties(30, List.of())) {
            @Override
            public boolean allowsHost(String host) {
                return !host.equals("blocked.example");
            }
        };
        PostingPageReader reader = reader(site, "team@jobs.example", Duration.ofSeconds(5), strict);

        assertThatThrownBy(() -> reader.read(URI.create(URL)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.POSTING_UNREADABLE));
        assertThat(site.requested).noneMatch(requested -> requested.contains("blocked"));
    }

    @Test
    @DisplayName("머리글의 글자 인코딩 이름이 틀려도 서버 오류를 내지 않는다")
    void badCharset() {
        site.put(URL, 200, "text/html; charset=-x", null, "<meta charset='utf-8'>" + PAGE);

        assertThat(reader().read(URI.create(URL)).content().title()).isEqualTo("백엔드 개발자");
    }

    @Test
    @DisplayName("열리지만 채용 공고가 아닌 페이지는 POSTING_NOT_FOUND")
    void notAPosting() {
        site.html(URL, "<title>회사 소개</title><main>우리 회사를 소개합니다</main>");

        assertFails(URL, ErrorCode.POSTING_NOT_FOUND);
    }

    private void assertFails(String url, ErrorCode errorCode) {
        assertThatThrownBy(() -> reader().read(URI.create(url)))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(errorCode));
    }

    private PostingPageReader reader() {
        return reader(site, "team@jobs.example", Duration.ofSeconds(5));
    }

    private PostingPageReader reader(PageFetcher fetcher, String contact, Duration timeout) {
        return reader(fetcher, contact, timeout, policy);
    }

    private PostingPageReader reader(PageFetcher fetcher, String contact, Duration timeout, ImportPolicy rules) {
        HostResolver resolver =
                host -> List.of(InetAddress.getByName(host.equals("internal.example") ? "10.0.0.1" : "93.184.216.34"));
        CrawlProperties properties = new CrawlProperties("", contact, Map.of(), List.of(), List.of());
        return new PostingPageReader(fetcher, throttle, resolver, properties, rules, timeout);
    }
}
