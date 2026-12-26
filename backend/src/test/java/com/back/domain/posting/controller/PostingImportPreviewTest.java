package com.back.domain.posting.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.posting.crawl.PostingSaver;
import com.back.global.security.LoginUser;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;

class PostingImportPreviewTest extends PostingImportTestBase {

    @Autowired
    private StringRedisTemplate redis;

    @Test
    @DisplayName("회사, 제목, 마감일을 읽어 주고 아무것도 저장하지 않는다")
    void readsWithoutSaving() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");

        preview(userId, url("/jobs/1?utm_source=x"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.url").value(url("/jobs/1")))
                .andExpect(jsonPath("$.data.companyName").value("지어낸상사"))
                .andExpect(jsonPath("$.data.title").value("백엔드 개발자"))
                .andExpect(jsonPath("$.data.deadline").value("2027-03-01"))
                .andExpect(jsonPath("$.data.existingPostingId").value(nullValue()));

        assertThat(count("select count(*) from job_postings where source_url like ?", "%" + host + "%"))
                .isZero();
    }

    @Test
    @DisplayName("수집 공고나 내 공고가 있으면 사이트를 열지 않고 그 id 를 준다")
    void existing() throws Exception {
        Long collected = collected(url("/jobs/1/"));
        page(url("/jobs/2"), "백엔드 개발자", "주요업무");
        add(userId, url("/jobs/2")).andExpect(status().isCreated());
        requested.clear();

        for (String entered : new String[] {url("/jobs/1"), url("/jobs/1/#apply")}) {
            preview(userId, entered)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.existingPostingId").value(collected))
                    .andExpect(jsonPath("$.data.title").value("수집한 공고"));
        }
        preview(userId, url("/jobs/2/"))
                .andExpect(jsonPath("$.data.existingPostingId").isNumber());

        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("남이 가져온 공고는 existingPostingId 에 나오지 않는다")
    void othersPostingIsHidden() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");
        add(newUser(), url("/jobs/1")).andExpect(status().isCreated());

        preview(userId, url("/jobs/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.existingPostingId").value(nullValue()));
    }

    @Test
    @DisplayName("https 이름 주소가 아니면 INVALID_URL 이고 요청하지 않는다")
    void invalidUrl() throws Exception {
        for (String entered : new String[] {
            "http://jobs.example/1", "https://localhost/1", "https://10.0.0.1/1", "주소 아님", "https://a.example:8080/"
        }) {
            preview(userId, entered)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_URL"));
        }
        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("안쪽으로 풀리는 이름은 요청하지 않고, 열리지 않는 주소와 같은 POSTING_NOT_FOUND")
    void internal() throws Exception {
        preview(userId, "https://internal.import.test/1")
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.error.code").value("POSTING_NOT_FOUND"));

        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("약관이 금지한 곳은 요청하지 않고, 그리로 넘기는 주소도 POSTING_UNREADABLE")
    void termsForbidden() throws Exception {
        redirect(url("/s/1"), "https://careers.daangn.com/jobs/1");

        for (String entered : new String[] {
            "https://daangn.com/1", "https://www.daangn.com/jobs/1", "https://acme.career.greetinghr.com/o/1"
        }) {
            preview(userId, entered)
                    .andExpect(status().is(422))
                    .andExpect(jsonPath("$.error.code").value("POSTING_UNREADABLE"))
                    .andExpect(jsonPath("$.error.message").value("이 주소는 읽지 못했어요. 회사 채용 페이지 링크를 넣어 주세요."));
        }
        assertThat(requested).isEmpty();

        preview(userId, url("/s/1"))
                .andExpect(jsonPath("$.error.code").value("POSTING_UNREADABLE"))
                .andExpect(jsonPath("$.error.message").value("이 주소는 읽지 못했어요. 회사 채용 페이지 링크를 넣어 주세요."));
        add(userId, url("/s/1")).andExpect(jsonPath("$.error.code").value("POSTING_UNREADABLE"));
        assertThat(requested).noneMatch(requestedUrl -> requestedUrl.contains("daangn"));
    }

    @Test
    @DisplayName("채용 포털은 요청하지 않고 회사 채용 페이지 링크를 안내한다")
    void portals() throws Exception {
        for (String entered : new String[] {
            "https://www.wanted.co.kr/wd/1",
            "https://www.saramin.co.kr/zf_user/1",
            "https://jumpit.saramin.co.kr/position/1",
            "https://jumpit.co.kr/position/1",
            "https://www.jobkorea.co.kr/Recruit/1",
            "https://www.rocketpunch.com/jobs/1"
        }) {
            preview(userId, entered)
                    .andExpect(status().is(422))
                    .andExpect(jsonPath("$.error.code").value("POSTING_UNREADABLE"))
                    .andExpect(jsonPath("$.error.message").value("이 주소는 읽지 못했어요. 회사 채용 페이지 링크를 넣어 주세요."));
        }
        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("로그인해야 한다")
    void needsLogin() throws Exception {
        preview(null, url("/jobs/1")).andExpect(status().isUnauthorized());
        add(null, url("/jobs/1")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("1분에 10번을 넘으면 TOO_MANY_REQUESTS")
    void rateLimit() throws Exception {
        for (int i = 0; i < 10; i++) {
            preview(userId, url("/missing")).andExpect(status().is(422));
        }

        preview(userId, url("/missing"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("TOO_MANY_REQUESTS"));
        assertThat(redis.getExpire("import:rate:" + userId)).isBetween(0L, 60L);
    }

    @Test
    @DisplayName("앞 요청이 진행 중이면 IMPORT_IN_PROGRESS 이고 남의 표는 지우지 않는다")
    void inProgress() throws Exception {
        redis.opsForValue().set("lock:import:" + userId, "other");

        preview(userId, url("/jobs/1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("IMPORT_IN_PROGRESS"));
        assertThat(redis.opsForValue().get("lock:import:" + userId)).isEqualTo("other");
        redis.delete("lock:import:" + userId);
    }

    @Test
    @DisplayName("한글이 그대로 든 주소는 %XX 로 바꿔 요청하고 저장한다. 바꿔 넣은 것과 같고, 두 번 바꾸지 않는다")
    void koreanPath() throws Exception {
        String encoded = url("/%EC%B1%84%EC%9A%A9?q=%EB%B0%B1");
        page(encoded, "백엔드 개발자", "주요업무");

        preview(userId, url("/채용?q=백"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.url").value(encoded));
        assertThat(requested).contains(encoded);
        add(userId, encoded).andExpect(jsonPath("$.data.created").value(true));
        requested.clear();

        for (String entered : new String[] {url("/채용?q=백"), encoded, url("/%EC%B1%84용?q=백")}) {
            add(userId, entered).andExpect(jsonPath("$.data.created").value(false));
        }
        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("한글 주소의 수집 공고는 그대로 넣어도, 바꿔 넣어도 찾는다")
    void koreanCollected() throws Exception {
        // 수집기가 저장하는 모양으로 넣는다.
        Long collected = collected(PostingSaver.normalize(url("/채용/1")).orElseThrow());

        for (String entered : new String[] {url("/채용/1"), url("/채용/1/"), url("/%EC%B1%84%EC%9A%A9/1")}) {
            preview(userId, entered)
                    .andExpect(jsonPath("$.data.existingPostingId").value(collected));
        }
        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("한글 도메인은 punycode 로 바꿔 읽는다")
    void koreanHost() throws Exception {
        String converted = "https://xn--3e0b707e." + host + "/1";
        page(converted, "백엔드 개발자", "주요업무");

        preview(userId, "https://한국." + host + "/1")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.url").value(converted));
    }

    @Test
    @DisplayName("바꾸면 안쪽 주소나 막힌 곳이 되는 글자도 바꾼 뒤에 검사한다")
    void checkedAfterConversion() throws Exception {
        preview(userId, "https://１２７.0.0.1/1")
                .andExpect(jsonPath("$.error.code").value("INVALID_URL"));
        preview(userId, "https://ｗａｎｔｅｄ.co.kr/1")
                .andExpect(jsonPath("$.error.code").value("POSTING_UNREADABLE"));
        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("바꾼 뒤 700자를 넘거나 글자가 깨진 주소는 INVALID_URL")
    void tooLongOrBroken() throws Exception {
        for (String entered : new String[] {url("/" + "가".repeat(90)), "https://a／b.한국/1"}) {
            preview(userId, entered)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("INVALID_URL"));
        }
        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("아주 긴 한글 호스트는 500 이 아니라 INVALID_URL")
    void tooLongHost() throws Exception {
        String entered = "https://" + "한".repeat(1900) + "/1";

        preview(userId, entered)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_URL"));
        add(userId, entered).andExpect(jsonPath("$.error.code").value("INVALID_URL"));
        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("스킴이나 호스트가 빠진 이상한 주소는 500 이 아니라 INVALID_URL")
    void noSchemeOrHost() throws Exception {
        Map<String, String> wrong = new LinkedHashMap<>();
        for (String entered : new String[] {
            "//회사.example/a",
            "//a.example/a",
            "//회사.example:443/a?q=1#x",
            "//",
            "/채용/1",
            "채용/1",
            "?q=한",
            "#한",
            "회사.example/a",
            "mailto:담당@회사.example",
            "https:회사.example",
            "https:/회사",
            "http:///a",
            "https:///채용",
            "file:///a",
            "https://",
            "https://:443/1",
            "https://@/1",
            "https://한글@/1",
            "https://한글:abc/1",
            ":한글"
        }) {
            var response = preview(userId, entered).andReturn().getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            if (response.getStatus() != 400 || !body.contains("INVALID_URL")) {
                wrong.put(entered, response.getStatus() + " " + body);
            }
        }
        assertThat(wrong).isEmpty();
        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("짝이 없는 대리 문자가 든 주소는 500 이 아니라 INVALID_URL")
    void loneSurrogate() throws Exception {
        // 직렬화하면 '?' 로 바뀌므로 JSON 을 글자 그대로 보낸다.
        mockMvc.perform(post("/api/v1/postings/import/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"url\":\"https://" + host + "/\\ud800\"}")
                        .with(authentication(
                                new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_URL"));
        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("보이지 않는 글자뿐인 제목과 회사는 읽지 않은 것으로 본다")
    void invisibleValues() throws Exception {
        html(url("/jobs/1"), """
                <meta property="og:site_name" content="\u200B\u3164">
                <meta property="og:title" content="\u200B">
                <title>백엔드 개발자</title><main>주요업무 자격요건</main>
                """);

        preview(userId, url("/jobs/1"))
                .andExpect(jsonPath("$.data.title").value("백엔드 개발자"))
                .andExpect(jsonPath("$.data.companyName").value(nullValue()));
    }
}
