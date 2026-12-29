package com.back.domain.schedule.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@IntegrationTest
@AutoConfigureMockMvc
class CalendarControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private Long userId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        // 추천은 직무, 연차, 기술을 모두 채운 회원에게만 보인다
        jdbc.update("insert into career_profiles (user_id, career_years) values (?, 3)", userId);
        jdbc.update("insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')", userId);
        jdbc.update(
                "insert into career_profile_skills (user_id, skill_id) select ?, id from skills where name = 'Java'",
                userId);
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("MY 는 내 일정과 담은 공고의 마감을 준다")
    void my() throws Exception {
        Long applicationId = savedPosting(userId, "토스", "Server Developer", "2031-05-31");
        addSchedule(applicationId, "토스 면접", "2031-05-23", "14:00", "15:00");
        Long othersApplicationId = savedPosting(fixture.createUser(), "당근", "백엔드", "2031-05-28");
        addSchedule(othersApplicationId, "당근 면접", "2031-05-23", "14:00", "15:00");

        List<Map<String, Object>> events = events("2031-05-01", "2031-05-31", "MY");

        assertThat(events).hasSize(2);
        assertThat(events.get(0))
                .containsEntry("type", "SCHEDULE")
                .containsEntry("layer", "MY")
                .containsEntry("date", "2031-05-23")
                .containsEntry("startTime", "14:00")
                .containsEntry("endTime", "15:00")
                .containsEntry("title", "토스 면접")
                .containsEntry("scheduleKind", "INTERVIEW")
                .containsEntry("applicationId", applicationId.intValue())
                .containsEntry("postingId", postingIdOf(applicationId));
        assertThat(events.get(1))
                .containsEntry("type", "DEADLINE")
                .containsEntry("layer", "MY")
                .containsEntry("date", "2031-05-31")
                .containsEntry("startTime", null)
                .containsEntry("endTime", null)
                .containsEntry("title", "토스 Server Developer")
                .containsEntry("applicationId", applicationId.intValue())
                .containsEntry("postingId", postingIdOf(applicationId))
                .containsEntry("applicationStatus", "APPLIED");
    }

    @Test
    @DisplayName("RECOMMENDED 는 내게 추천된 공고의 마감만 준다")
    void recommended() throws Exception {
        addSchedule(savedPosting(userId, "네이버", "인프라", "2031-05-28"), "네이버 면접", "2031-05-23", null, null);
        Integer recommendedId = unsavedPosting("당근", "백엔드", "2031-05-28");
        Integer notRecommendedId = unsavedPosting("토스", "프론트엔드", "2031-05-28");
        Integer othersId = unsavedPosting("카카오", "데이터", "2031-05-28");
        addScore(userId, recommendedId, true);
        addScore(userId, notRecommendedId, false);
        addScore(fixture.createUser(), othersId, true);

        List<Map<String, Object>> events = events("2031-05-01", "2031-05-31", "RECOMMENDED");

        assertThat(events).hasSize(1);
        assertThat(events.getFirst())
                .containsEntry("type", "DEADLINE")
                .containsEntry("layer", "RECOMMENDED")
                .containsEntry("date", "2031-05-28")
                .containsEntry("title", "당근 백엔드")
                .containsEntry("applicationId", null)
                .containsEntry("postingId", recommendedId)
                .containsEntry("applicationStatus", null);
    }

    @Test
    @DisplayName("ALL 은 볼 수 있는 모든 공고의 마감을 주고, 다른 사용자가 가져온 공고와 회사 요청으로 내린 공고는 뺀다")
    void all() throws Exception {
        Integer crawledId = unsavedPosting("토스", "서버", "2031-05-10");
        Integer mineId = unsavedPosting("당근", "백엔드", "2031-05-11");
        jdbc.update("update job_postings set source_type = 'USER', owner_user_id = ? where id = ?", userId, mineId);
        Integer othersId = unsavedPosting("카카오", "데이터", "2031-05-12");
        jdbc.update(
                "update job_postings set source_type = 'USER', owner_user_id = ? where id = ?",
                fixture.createUser(),
                othersId);
        Integer takenDownId = unsavedPosting("네이버", "인프라", "2031-05-13");
        jdbc.update("update job_postings set source_url = concat('removed:', id) where id = ?", takenDownId);

        List<Map<String, Object>> events = events("2031-05-01", "2031-05-31", "ALL");

        assertThat(events).extracting("postingId").containsExactly(crawledId, mineId);
        assertThat(events).extracting("layer").containsOnly("ALL");
    }

    @Test
    @DisplayName("원문이 마감일 전에 내려간 공고는 담은 사람의 MY 에만 나온다. 마감일이 지나 닫힌 공고는 모두 나온다")
    void removedBeforeDeadline() throws Exception {
        Integer removedId = unsavedPosting("토스", "서버", "2001-05-10");
        jdbc.update("update job_postings set source_removed_at = '2001-05-09 23:59:59' where id = ?", removedId);
        Integer expiredId = unsavedPosting("당근", "백엔드", "2001-05-11");
        Integer removedLaterId = unsavedPosting("카카오", "데이터", "2001-05-12");
        jdbc.update("update job_postings set source_removed_at = '2001-05-20 09:00:00' where id = ?", removedLaterId);
        for (Integer postingId : List.of(removedId, expiredId, removedLaterId)) {
            jdbc.update("update job_postings set status = 'CLOSED' where id = ?", postingId);
            addScore(userId, postingId, true);
        }

        for (String layer : List.of("RECOMMENDED", "ALL")) {
            assertThat(events("2001-05-01", "2001-05-31", layer))
                    .extracting("postingId")
                    .containsExactly(expiredId, removedLaterId);
        }

        save(removedId);
        assertThat(events("2001-05-01", "2001-05-31", "MY"))
                .extracting("postingId")
                .containsExactly(removedId);
    }

    @Test
    @DisplayName("같은 공고가 켜 둔 여러 층에 걸리면 MY, RECOMMENDED, ALL 순서로 먼저 해당하는 하나만 나온다")
    void oneLayerPerPosting() throws Exception {
        Integer savedId = unsavedPosting("토스", "서버", "2031-05-10");
        Integer recommendedId = unsavedPosting("당근", "백엔드", "2031-05-11");
        Integer plainId = unsavedPosting("카카오", "데이터", "2031-05-12");
        save(savedId);
        addScore(userId, savedId, true);
        addScore(userId, recommendedId, true);

        List<Map<String, Object>> every = events("2031-05-01", "2031-05-31", "ALL,RECOMMENDED,MY");
        List<Map<String, Object>> withoutMy = events("2031-05-01", "2031-05-31", "ALL,RECOMMENDED");
        List<Map<String, Object>> onlyAll = events("2031-05-01", "2031-05-31", "ALL");

        assertThat(every).extracting("postingId").containsExactly(savedId, recommendedId, plainId);
        assertThat(every).extracting("layer").containsExactly("MY", "RECOMMENDED", "ALL");
        assertThat(withoutMy).extracting("layer").containsExactly("RECOMMENDED", "RECOMMENDED", "ALL");
        assertThat(onlyAll).extracting("layer").containsExactly("ALL", "ALL", "ALL");
        assertThat(onlyAll.getFirst().get("applicationId")).isNotNull();
    }

    @Test
    @DisplayName("layers 를 보내지 않으면 MY 와 RECOMMENDED 만 나온다")
    void defaultLayers() throws Exception {
        Integer savedId = unsavedPosting("토스", "서버", "2031-05-10");
        Integer recommendedId = unsavedPosting("당근", "백엔드", "2031-05-11");
        unsavedPosting("카카오", "데이터", "2031-05-12");
        save(savedId);
        addScore(userId, recommendedId, true);

        String response =
                body(perform(get("/api/v1/calendar").param("from", "2031-05-01").param("to", "2031-05-31"))
                        .andExpect(status().isOk()));

        assertThat(JsonPath.<List<Integer>>read(response, "$.data.events[*].postingId"))
                .containsExactly(savedId, recommendedId);
    }

    @Test
    @DisplayName("날짜 순, 같은 날은 시간 순이고, 시간이 없는 항목은 뒤에 온다")
    void order() throws Exception {
        savedPosting(userId, "가", "같은 날 마감", "2031-05-10");
        savedPosting(userId, "나", "이른 마감", "2031-05-09");
        Long applicationId = savedPosting(userId, "다", "늦은 마감", "2031-05-12");
        addSchedule(applicationId, "이튿날", "2031-05-11", "09:00", null);
        addSchedule(applicationId, "시간 없음", "2031-05-10", null, null);
        addSchedule(applicationId, "오후", "2031-05-10", "14:00", null);
        addSchedule(applicationId, "오전", "2031-05-10", "09:00", "10:00");

        assertThat(events("2031-05-01", "2031-05-31", "MY"))
                .extracting("title")
                .containsExactly("나 이른 마감", "오전", "오후", "시간 없음", "가 같은 날 마감", "이튿날", "다 늦은 마감");
    }

    @Test
    @DisplayName("from 과 to 당일을 포함하고, 기간 밖의 날짜와 상시 채용 공고는 나오지 않는다")
    void period() throws Exception {
        for (String day : List.of("2031-05-09", "2031-05-10", "2031-05-12", "2031-05-13")) {
            addSchedule(savedPosting(userId, "회사", "마감 " + day, day), "일정 " + day, day, null, null);
        }
        savedPosting(userId, "회사", "상시 채용", null);

        assertThat(events("2031-05-10", "2031-05-12", "MY,ALL"))
                .extracting("title")
                .containsExactly("일정 2031-05-10", "회사 마감 2031-05-10", "일정 2031-05-12", "회사 마감 2031-05-12");
    }

    @ParameterizedTest(name = "{0} ~ {1}, {2} => {3}")
    @DisplayName("기간은 62일까지고, 날짜나 layers 가 잘못되면 400을 준다")
    @CsvSource({
        "2031-05-01, 2031-07-01, MY, 200",
        "2031-05-01, 2031-07-02, MY, 400",
        "2031-05-01, 2031-05-01, MY, 200",
        "2031-05-02, 2031-05-01, MY, 400",
        ", 2031-05-01, MY, 400",
        "2031-05-01, , MY, 400",
        "2031-13-01, 2031-05-01, MY, 400",
        "2031-05-01, 2031-05-31, OTHER, 400",
        "2031-05-01, 2031-05-31, 'MY,,ALL', 400",
        "2031-05-01, 2031-05-31, 'MY,', 400",
        "2031-05-01, 2031-05-31, ',', 400"
    })
    void validation(String from, String to, String layers, int expected) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/v1/calendar").param("layers", layers);
        if (from != null) {
            request.param("from", from);
        }
        if (to != null) {
            request.param("to", to);
        }

        perform(request).andExpect(status().is(expected));
    }

    @Test
    @DisplayName("로그인하지 않으면 401을 준다")
    void loginRequired() throws Exception {
        mockMvc.perform(get("/api/v1/calendar").param("from", "2031-05-01").param("to", "2031-05-31"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("시간이 겹치는 일정은 다른 회사 지원의 것이어도 모두 겹침을 표시한다. 마감에는 겹침 표시가 없다")
    void hasOverlap() throws Exception {
        Long applicationId = savedPosting(userId, "토스", "서버", "2031-05-23");
        addSchedule(applicationId, "토스 면접", "2031-05-23", "14:00", "15:00");
        addSchedule(savedPosting(userId, "당근", "백엔드", null), "당근 면접", "2031-05-23", "14:30", null);
        addSchedule(applicationId, "저녁", "2031-05-23", "18:00", null);

        assertThat(events("2031-05-01", "2031-05-31", "MY"))
                .extracting(event -> event.get("title"), event -> event.get("hasOverlap"))
                .containsExactly(tuple("토스 면접", true), tuple("당근 면접", true), tuple("저녁", false), tuple("토스 서버", null));
    }

    @Test
    @DisplayName("시간이 없거나 날짜가 다르거나 남의 일정과는 겹치지 않는다. 끝과 시작이 맞닿아도 겹치지 않는다")
    void noOverlap() throws Exception {
        Long applicationId = savedPosting(userId, "토스", "서버", null);
        addSchedule(applicationId, "기준", "2031-05-23", "14:00", "15:00");
        addSchedule(applicationId, "맞닿은 앞", "2031-05-23", "13:00", "14:00");
        addSchedule(applicationId, "맞닿은 뒤", "2031-05-23", "15:00", "16:00");
        addSchedule(applicationId, "시간 없음", "2031-05-23", null, null);
        addSchedule(applicationId, "시간 없음 둘", "2031-05-23", null, null);
        addSchedule(applicationId, "다른 날", "2031-05-24", "14:00", "15:00");
        Long othersApplicationId = savedPosting(fixture.createUser(), "당근", "백엔드", null);
        addSchedule(othersApplicationId, "남의 일정", "2031-05-23", "14:00", "15:00");

        assertThat(events("2031-05-01", "2031-05-31", "MY"))
                .hasSize(6)
                .extracting(event -> event.get("hasOverlap"))
                .containsOnly(false);
    }

    private Long savedPosting(Long ownerId, String companyName, String title, String deadline) {
        Long applicationId = fixture.addApplication(ownerId, companyName, title, "APPLIED");
        jdbc.update("update job_postings set deadline = ? where id = ?", deadline, postingIdOf(applicationId));
        return applicationId;
    }

    private void addSchedule(Long applicationId, String title, String date, String startTime, String endTime) {
        jdbc.update(
                "insert into application_status_histories (application_id, status) values (?, 'APPLIED')",
                applicationId);
        jdbc.update(
                "insert into schedules (application_id, status_history_id, kind, title, schedule_date, start_time, end_time)"
                        + " select ?, max(id), 'INTERVIEW', ?, ?, ?, ? from application_status_histories where application_id = ?",
                applicationId,
                title,
                date,
                startTime,
                endTime,
                applicationId);
    }

    private Integer unsavedPosting(String companyName, String title, String deadline) {
        return postingIdOf(savedPosting(fixture.createUser(), companyName, title, deadline));
    }

    private void save(Integer postingId) {
        jdbc.update(
                "insert into applications (user_id, posting_id, status) values (?, ?, 'PREPARING')", userId, postingId);
    }

    private void addScore(Long ownerId, Integer postingId, boolean recommended) {
        jdbc.update(
                "insert into recommendation_scores (user_id, posting_id, required_score, preferred_score, talent_score,"
                        + " total_score, is_recommended) values (?, ?, 0, 0, 0, 0, ?)",
                ownerId,
                postingId,
                recommended);
    }

    private Integer postingIdOf(Long applicationId) {
        return jdbc.queryForObject("select posting_id from applications where id = ?", Integer.class, applicationId);
    }

    private List<Map<String, Object>> events(String from, String to, String layers) throws Exception {
        return JsonPath.read(
                body(perform(get("/api/v1/calendar")
                                .param("from", from)
                                .param("to", to)
                                .param("layers", layers))
                        .andExpect(status().isOk())),
                "$.data.events");
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
