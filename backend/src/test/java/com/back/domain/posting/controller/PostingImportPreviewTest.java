package com.back.domain.posting.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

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
}
