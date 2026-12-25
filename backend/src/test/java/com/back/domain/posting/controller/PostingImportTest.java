package com.back.domain.posting.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.posting.crawl.PageFetcher.FetchedPage;
import com.back.support.RecommendationFixture;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tag;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PostingImportTest extends PostingImportTestBase {

    @Test
    @DisplayName("공고를 내 것으로 만들고 '준비 중' 지원과 이력을 만든다. 본문과 해시는 서버가 읽은 값이다")
    void creates() throws Exception {
        page(url("/jobs/1"), "원래 제목", "<p>주요업무 API</p>");

        add(userId, url("/jobs/1?utm_source=x"), "지어낸상사", "고친 제목")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.postingId").isNumber())
                .andExpect(jsonPath("$.data.applicationId").isNumber())
                .andExpect(jsonPath("$.data.created").value(true))
                .andExpect(jsonPath("$.data.reused").value(false));

        Map<String, Object> posting = posting(userId);
        assertThat(posting)
                .containsEntry("source_type", "USER")
                .containsEntry("title", "고친 제목")
                .containsEntry("source_url", url("/jobs/1"))
                .containsEntry("description", "주요업무 API")
                .containsEntry("requirement_status", "PENDING");
        assertThat(posting.get("deadline").toString()).isEqualTo("2027-03-01");
        assertThat((String) posting.get("content_hash")).hasSize(64);
        assertThat(count(
                        "select count(*) from application_status_histories h join applications a on a.id = h.application_id"
                                + " where a.user_id = ? and h.status = 'PREPARING'",
                        userId))
                .isOne();
    }

    @Test
    @DisplayName("읽지 못하면 공고도 지원도 만들지 않는다")
    void unreadable() throws Exception {
        add(userId, url("/missing"))
                .andExpect(status().is(422))
                .andExpect(jsonPath("$.error.code").value("POSTING_NOT_FOUND"));

        assertThat(postings(userId)).isZero();
        assertThat(applications(userId)).isZero();
    }

    @Test
    @DisplayName("본문이 비면 NULL 로 두고 요건 정리를 하지 않게 FAILED 로 둔다")
    void emptyBody() throws Exception {
        html(url("/jobs/1"), """
                <script type="application/ld+json">{"@type":"JobPosting","title":"제목만"}</script><body></body>
                """);

        add(userId, url("/jobs/1")).andExpect(status().isCreated());

        assertThat(posting(userId))
                .containsEntry("description", null)
                .containsEntry("content_hash", null)
                .containsEntry("requirement_status", "FAILED");
    }

    @Test
    @DisplayName("칸이 비었거나 길면 VALIDATION_FAILED")
    void validation() throws Exception {
        add(userId, url("/jobs/1"), " ", "제목").andExpect(status().isBadRequest());
        add(userId, url("/jobs/1"), "지어낸상사", "제".repeat(201))
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        send(
                        userId,
                        "/api/v1/postings/import",
                        Map.of("url", url("/1"), "companyName", "지어낸상사", "title", "t", "deadline", "+10000-01-01"))
                .andExpect(status().isBadRequest());
        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("수집 공고의 주소로는 내 공고가 생기지 않는다. 끝의 /, # 뒤, 넘기는 짧은 주소도 같다")
    void collectedIsNotCopied() throws Exception {
        Long collected = collected(url("/jobs/1/"));
        Long other = collected(url("/jobs/2"));
        redirect(url("/s/2"), "/jobs/2");
        page(url("/jobs/2"), "백엔드 개발자", "주요업무");

        add(userId, url("/jobs/1#apply"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.postingId").value(collected))
                .andExpect(jsonPath("$.data.created").value(false));
        add(userId, url("/s/2")).andExpect(jsonPath("$.data.postingId").value(other));

        assertThat(postings(userId)).isZero();
    }

    @Test
    @DisplayName("같은 주소를 두 번 넣어도 공고와 지원이 하나다")
    void twice() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");

        add(userId, url("/jobs/1")).andExpect(jsonPath("$.data.created").value(true));
        add(userId, url("/jobs/1/"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.created").value(false));

        assertThat(postings(userId)).isOne();
        assertThat(applications(userId)).isOne();
    }

    @Test
    @DisplayName(":443 을 붙인 주소와 그리로 넘기는 주소도 수집 공고를 찾는다")
    void defaultPort() throws Exception {
        Long collected = collected(url("/jobs/1"));
        redirect(url("/s/1"), "https://" + host + ":443/jobs/1");
        page("https://" + host + ":443/jobs/1", "백엔드 개발자", "주요업무");

        add(userId, "https://" + host + ":443/jobs/1")
                .andExpect(jsonPath("$.data.postingId").value(collected));
        add(userId, url("/s/1")).andExpect(jsonPath("$.data.postingId").value(collected));

        assertThat(postings(userId)).isZero();
    }

    @Test
    @DisplayName("수집 주소에 :443 이 적혀 있어도 찾는다")
    void collectedWithPort() throws Exception {
        Long collected = collected("https://" + host + ":443/jobs/1");
        Long slashed = collected("https://" + host + ":443/jobs/2/");

        add(userId, url("/jobs/1")).andExpect(jsonPath("$.data.postingId").value(collected));
        add(userId, url("/jobs/2#apply")).andExpect(jsonPath("$.data.postingId").value(slashed));

        assertThat(postings(userId)).isZero();
    }

    @Test
    @DisplayName("내가 담은 주소를 나중에 수집해도 내 지원을 돌려주고 지원이 늘지 않는다")
    void collectedLater() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");
        add(userId, url("/jobs/1")).andExpect(status().isCreated());
        Long mine = (Long) posting(userId).get("id");
        collected(url("/jobs/1"));

        preview(userId, url("/jobs/1"))
                .andExpect(jsonPath("$.data.existingPostingId").value(mine));
        add(userId, url("/jobs/1"))
                .andExpect(jsonPath("$.data.postingId").value(mine))
                .andExpect(jsonPath("$.data.created").value(false));

        assertThat(applications(userId)).isOne();
    }

    @Test
    @DisplayName("'#' 뒤의 위치 표시만 다른 주소는 같은 공고다. '#/' 경로는 다른 공고다")
    void anchors() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");
        page(url("/jobs/1#apply"), "백엔드 개발자", "주요업무");
        page(url("/jobs/2"), "백엔드 개발자", "주요업무");
        page(url("/jobs/2#apply"), "백엔드 개발자", "주요업무");
        page(url("/app#/jobs/1"), "백엔드 개발자", "주요업무");
        page(url("/app#!/jobs/2"), "백엔드 개발자", "주요업무");

        add(userId, url("/jobs/1#apply")).andExpect(jsonPath("$.data.created").value(true));
        add(userId, url("/jobs/1")).andExpect(jsonPath("$.data.created").value(false));
        add(userId, url("/jobs/2")).andExpect(jsonPath("$.data.created").value(true));
        add(userId, url("/jobs/2#apply")).andExpect(jsonPath("$.data.created").value(false));
        assertThat(postings(userId)).isEqualTo(2);

        Long other = newUser();
        add(other, url("/app#/jobs/1")).andExpect(jsonPath("$.data.created").value(true));
        add(other, url("/app#!/jobs/2")).andExpect(jsonPath("$.data.created").value(true));
        assertThat(postings(other)).isEqualTo(2);
    }

    @Test
    @DisplayName("경로의 대소문자만 다른 내 공고가 있으면 다른 공고를 담지 않고 CONFLICT")
    void caseOnlyDifference() throws Exception {
        page(url("/jobs/A"), "백엔드 개발자", "주요업무");
        page(url("/jobs/a"), "백엔드 개발자", "다른 공고");
        add(userId, url("/jobs/A")).andExpect(status().isCreated());

        add(userId, url("/jobs/a"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONFLICT"));

        assertThat(postings(userId)).isOne();
        assertThat(applications(userId)).isOne();
    }

    @Test
    @DisplayName("앞 요청이 읽는 동안 다시 넣으면 IMPORT_IN_PROGRESS 이고, 앞 요청만 담는다")
    void concurrently() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        doAnswer(call -> {
                    URI uri = call.getArgument(0);
                    if (uri.toString().equals(url("/jobs/1")) && first.getAndSet(false)) {
                        reading.countDown();
                        release.await(10, TimeUnit.SECONDS);
                    }
                    return pages.getOrDefault(uri.toString(), new FetchedPage(404, "text/plain", null, new byte[0]));
                })
                .when(fetcher)
                .fetch(any(), anyString());
        CompletableFuture<Integer> running = CompletableFuture.supplyAsync(() -> {
            try {
                return add(userId, url("/jobs/1")).andReturn().getResponse().getStatus();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(reading.await(10, TimeUnit.SECONDS)).isTrue();

        try {
            add(userId, url("/jobs/1"))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error.code").value("IMPORT_IN_PROGRESS"));
        } finally {
            release.countDown();
        }

        assertThat(running.get(10, TimeUnit.SECONDS)).isEqualTo(201);
        assertThat(postings(userId)).isOne();
        assertThat(applications(userId)).isOne();
    }

    @Test
    @DisplayName("뺀 공고를 다시 가져오면 예전 공고를 다시 담고 사이트를 열지 않는다")
    void removedAndAddedAgain() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");
        add(userId, url("/jobs/1")).andExpect(status().isCreated());
        Long posting = (Long) posting(userId).get("id");
        jdbc.update("delete from applications where user_id = ?", userId);
        requested.clear();

        add(userId, url("/jobs/1")).andExpect(jsonPath("$.data.postingId").value(posting));

        assertThat(postings(userId)).isOne();
        assertThat(applications(userId)).isOne();
        assertThat(requested).isEmpty();
    }

    @Test
    @DisplayName("가져온 공고는 다른 사용자의 목록과 상세에 나오지 않는다")
    void onlyMine() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");
        add(userId, url("/jobs/1")).andExpect(status().isCreated());
        Long posting = (Long) posting(userId).get("id");

        mockMvc.perform(get("/api/v1/postings/{id}", posting)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/postings").param("query", "지어낸상사"))
                .andExpect(jsonPath("$.data.items[?(@.id == " + posting + ")]").isEmpty());
    }

    @Test
    @DisplayName("담기 전에 한 분석을 지원에 연결한다")
    void linksAnalysis() throws Exception {
        Long collected = collected(url("/jobs/1"));
        jdbc.update(
                "insert into tailored_analyses (user_id, posting_id, bundle_key, status) values (?, ?, ?, 'DONE')",
                userId,
                collected,
                "a".repeat(64));

        add(userId, url("/jobs/1")).andExpect(status().isCreated());

        assertThat(count(
                        "select count(*) from tailored_analyses where user_id = ? and application_id is not null",
                        userId))
                .isOne();
    }

    @Test
    @DisplayName("새 공고는 설정한 하루 횟수까지다. 이미 있는 공고를 담는 것은 걸리지 않는다")
    void dailyLimit() throws Exception {
        for (int i = 1; i <= 3; i++) {
            page(url("/jobs/" + i), "백엔드 개발자", "주요업무" + i);
        }
        collected(url("/jobs/c"));
        add(userId, url("/jobs/1")).andExpect(status().isCreated());
        add(userId, url("/jobs/2")).andExpect(status().isCreated());

        add(userId, url("/jobs/3"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("DAILY_IMPORT_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.error.details.resetAt").exists());
        add(userId, url("/jobs/1")).andExpect(status().isCreated());
        add(userId, url("/jobs/c")).andExpect(status().isCreated());
        assertThat(postings(userId)).isEqualTo(2);
    }

    @Test
    @DisplayName("다른 사람이 정리한 같은 주소, 같은 본문이면 요건을 바로 복사하고 횟수에 넣지 않는다")
    void reuses() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");
        Long other = newUser();
        add(other, url("/jobs/1"), "지어낸다른이름", "남이 고친 제목").andExpect(status().isCreated());
        Long source = (Long) posting(other).get("id");
        organized(source);
        page(url("/jobs/2"), "백엔드 개발자", "우대2");
        page(url("/jobs/3"), "백엔드 개발자", "우대3");
        add(userId, url("/jobs/2")).andExpect(status().isCreated());

        add(userId, url("/jobs/1"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.created").value(true))
                .andExpect(jsonPath("$.data.reused").value(true));

        assertThat(jdbc.queryForMap(
                        "select p.title, p.requirement_status, r.content from job_postings p"
                                + " join posting_requirements r on r.posting_id = p.id"
                                + " where p.owner_user_id = ? and p.source_url = ?",
                        userId,
                        url("/jobs/1")))
                .containsEntry("title", "백엔드 개발자")
                .containsEntry("requirement_status", "DONE")
                .containsEntry("content", "지어낸 요건");
        // 상한 2: 재사용한 것은 세지 않아 하나가 남아 있다
        add(userId, url("/jobs/3")).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("요건을 복사해 온 가져온 공고는 바로 주인의 추천 점수를 계산한다")
    void reusedPostingIsScoredAtOnce() throws Exception {
        RecommendationFixture fixture = new RecommendationFixture(jdbc);
        fixture.profile(userId, 3, "Java");
        fixture.base(userId, "RESUME");
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");
        Long other = newUser();
        add(other, url("/jobs/1")).andExpect(status().isCreated());
        Long source = (Long) posting(other).get("id");
        // 필수 요건이 두 개는 있어야 점수를 만든다
        organized(source);
        organized(source);
        // 기준이 하나도 없으면 점수를 만들지 않는다
        jdbc.update("update posting_requirements set match_mode = 'ANY' where posting_id = ?", source);
        jdbc.update(
                "insert into posting_requirement_skills (requirement_id, skill_id)"
                        + " select r.id, s.id from posting_requirements r join skills s on s.name = 'Java'"
                        + " where r.posting_id = ?",
                source);

        add(userId, url("/jobs/1")).andExpect(jsonPath("$.data.reused").value(true));

        Long mine = (Long) posting(userId).get("id");
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> assertThat(fixture.scores(userId, mine)).hasSize(1));
        jdbc.update("delete from documents where user_id = ?", userId);
    }

    @Test
    @DisplayName("본문이 다르면 재사용하지 않는다")
    void changedBodyIsNotReused() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");
        Long other = newUser();
        add(other, url("/jobs/1")).andExpect(status().isCreated());
        organized((Long) posting(other).get("id"));
        page(url("/jobs/1"), "백엔드 개발자", "바뀐 본문");

        add(userId, url("/jobs/1")).andExpect(jsonPath("$.data.reused").value(false));
    }

    @Test
    @DisplayName("제목, 회사, 마감일을 다르게 고쳐도 content_hash 는 같다")
    void hashIgnoresEdits() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");
        Long other = newUser();

        add(userId, url("/jobs/1"), "지어낸상사", "가").andExpect(status().isCreated());
        add(other, url("/jobs/1"), "지어낸회사", "나").andExpect(status().isCreated());

        assertThat(posting(userId).get("content_hash")).isEqualTo(posting(other).get("content_hash"));
    }

    @Autowired
    private MeterRegistry meters;

    @Test
    @DisplayName("결과와 실패 까닭을 숫자로 남긴다. 주소와 회사는 이름표에 넣지 않는다")
    void measures() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");
        double created = imported("add", "created", "none");
        double existing = imported("add", "existing", "none");
        double failed = imported("preview", "failed", "posting_not_found");

        add(userId, url("/jobs/1")).andExpect(status().isCreated());
        add(userId, url("/jobs/1")).andExpect(status().isCreated());
        preview(userId, url("/missing")).andExpect(status().is(422));

        assertThat(imported("add", "created", "none")).isEqualTo(created + 1);
        assertThat(imported("add", "existing", "none")).isEqualTo(existing + 1);
        assertThat(imported("preview", "failed", "posting_not_found")).isEqualTo(failed + 1);
        assertThat(meters.find("posting.import.fetch").timers()).isNotEmpty();
        assertThat(meters.getMeters().stream()
                        .filter(meter -> meter.getId().getName().startsWith("posting.import"))
                        .flatMap(meter -> meter.getId().getTags().stream())
                        .map(Tag::getValue))
                .noneMatch(value -> value.contains(host) || value.contains("지어낸"));
    }

    private double imported(String step, String result, String reason) {
        Counter counter = meters.find("posting.import")
                .tags("step", step, "result", result, "reason", reason)
                .counter();
        return counter == null ? 0 : counter.count();
    }

    private void organized(Long postingId) {
        jdbc.update("update job_postings set requirement_status = 'DONE' where id = ?", postingId);
        jdbc.update(
                "insert into posting_requirements (posting_id, kind, content, sort_order) values (?, 'REQUIRED', '지어낸 요건', 0)",
                postingId);
    }

    private Map<String, Object> posting(Long user) {
        return jdbc.queryForMap("select * from job_postings where owner_user_id = ?", user);
    }

    private int postings(Long user) {
        return count("select count(*) from job_postings where owner_user_id = ?", user);
    }

    private int applications(Long user) {
        return count("select count(*) from applications where user_id = ?", user);
    }

    @Test
    @DisplayName("보이지 않는 글자뿐인 회사와 제목은 빈 값이라 VALIDATION_FAILED")
    void invisibleNames() throws Exception {
        page(url("/jobs/1"), "백엔드 개발자", "주요업무");

        for (String blank : new String[] {"", "\u00A0", "\u200B", " \u3164\u200B "}) {
            add(userId, url("/jobs/1"), blank, "제목")
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.fieldErrors.length()").value(1));
            add(userId, url("/jobs/1"), "지어낸상사", blank)
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        }
        assertThat(requested).isEmpty();
    }
}
