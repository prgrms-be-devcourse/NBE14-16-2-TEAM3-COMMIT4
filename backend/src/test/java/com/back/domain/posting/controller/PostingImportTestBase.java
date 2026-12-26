package com.back.domain.posting.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.back.domain.posting.crawl.HostResolver;
import com.back.domain.posting.crawl.PageFetcher.FetchedPage;
import com.back.domain.posting.crawl.PinnedPageFetcher;
import com.back.domain.posting.crawl.RequestThrottle;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

/**
 * 가져오기 API 테스트의 바탕. 바깥 사이트와 DNS 는 가짜다.
 *
 * <p>잠금과 동시 요청을 보려고 트랜잭션으로 감싸지 않는다. 테스트마다 새 호스트를 쓰고 만든 것은 끝나면 지운다.
 */
@IntegrationTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {"app.crawl.contact=team@import.test", "app.posting-import.daily-limit=2"})
abstract class PostingImportTestBase {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ObjectMapper objectMapper;

    @MockitoBean
    PinnedPageFetcher fetcher;

    @MockitoBean
    HostResolver resolver;

    @MockitoBean
    RequestThrottle throttle;

    final Map<String, FetchedPage> pages = new ConcurrentHashMap<>();
    final List<String> requested = java.util.Collections.synchronizedList(new ArrayList<>());
    private final List<Long> users = new ArrayList<>();

    String host;
    Long userId;

    @BeforeEach
    void setUpSite() throws Exception {
        host = "s" + UUID.randomUUID().toString().substring(0, 8) + ".import.test";
        userId = newUser();
        when(resolver.resolve(anyString()))
                .thenAnswer(call -> List.of(InetAddress.getByName(
                        call.<String>getArgument(0).startsWith("internal.") ? "10.0.0.1" : "93.184.216.34")));
        when(throttle.execute(anyString(), any(), any()))
                .thenAnswer(
                        call -> call.<RequestThrottle.Request<?>>getArgument(2).send());
        when(fetcher.fetch(any(), anyString())).thenAnswer(call -> {
            URI uri = call.getArgument(0);
            requested.add(uri.toString());
            return pages.getOrDefault(uri.toString(), new FetchedPage(404, "text/plain", null, new byte[0]));
        });
    }

    @AfterEach
    void cleanUp() {
        // 지원, 가져온 공고, 분석은 사용자를 지우면 함께 지워진다.
        users.forEach(id -> jdbc.update("delete from users where id = ?", id));
        jdbc.update("delete from job_postings where source_url like '%.import.test%'");
        jdbc.update("delete from companies where name like '지어낸%'"
                + " and not exists (select 1 from job_postings p where p.company_id = companies.id)");
    }

    Long newUser() {
        Long id = PostingFixture.insertUser(jdbc, UUID.randomUUID() + "@import.test");
        users.add(id);
        return id;
    }

    String url(String path) {
        return "https://" + host + path;
    }

    void page(String url, String title, String body) {
        html(url, """
                <script type="application/ld+json">
                {"@type":"JobPosting","title":"%s","hiringOrganization":{"name":"지어낸상사"},
                 "validThrough":"2027-03-01","description":"%s"}
                </script>
                """.formatted(title, body));
    }

    void html(String url, String html) {
        pages.put(url, new FetchedPage(200, "text/html", null, html.getBytes(StandardCharsets.UTF_8)));
    }

    void redirect(String url, String location) {
        pages.put(url, new FetchedPage(302, "text/plain", location, new byte[0]));
    }

    /** 수집한 공고 하나. 주인이 없어 모두에게 보인다. */
    Long collected(String url) {
        String company = "지어낸수집사" + UUID.randomUUID();
        jdbc.update("insert into companies (name) values (?)", company);
        jdbc.update(
                "insert into job_postings (company_id, source_type, title, source_url)"
                        + " select id, 'CRAWLED', '수집한 공고', ? from companies where name = ?",
                url,
                company);
        return jdbc.queryForObject(
                "select id from job_postings where owner_user_id is null and source_url = ?", Long.class, url);
    }

    ResultActions preview(Long user, String url) throws Exception {
        return send(user, "/api/v1/postings/import/preview", Map.of("url", url));
    }

    ResultActions add(Long user, String url) throws Exception {
        return add(user, url, "지어낸상사", "백엔드 개발자");
    }

    ResultActions add(Long user, String url, String company, String title) throws Exception {
        return send(
                user,
                "/api/v1/postings/import",
                Map.of("url", url, "companyName", company, "title", title, "deadline", "2027-03-01"));
    }

    ResultActions send(Long user, String path, Map<String, ?> body) throws Exception {
        var request = post(path).contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body));
        if (user != null) {
            request.with(authentication(new UsernamePasswordAuthenticationToken(new LoginUser(user), null, List.of())));
        }
        return mockMvc.perform(request);
    }

    int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }
}
