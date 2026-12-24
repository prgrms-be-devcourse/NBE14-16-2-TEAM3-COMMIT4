package com.back.domain.home.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
@AutoConfigureMockMvc
class HomeControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private final LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
    private DocumentFixture fixture;
    private Long userId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("로그인하지 않으면 401을 준다")
    void loginRequired() throws Exception {
        mockMvc.perform(get("/api/v1/home")).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("week 는 오늘부터 7칸이고 마감은 회사 이름으로 적으며, 7일 밖의 항목은 나오지 않는다")
    void week() throws Exception {
        Long applicationId = savedPosting(userId, "토스", "서버", today.plusDays(6));
        addSchedule(applicationId, "어제 면접", today.minusDays(1), "10:00");
        addSchedule(applicationId, "첫날 면접", today, "10:00");
        addSchedule(applicationId, "여드레째 면접", today.plusDays(7), "10:00");

        List<Map<String, Object>> week = home().read("$.data.week");

        assertThat(week)
                .extracting("date")
                .containsExactlyElementsOf(today.datesUntil(today.plusDays(7))
                        .map(LocalDate::toString)
                        .toList());
        assertThat(week).extracting("isToday").containsExactly(true, false, false, false, false, false, false);
        assertThat(week)
                .extracting("isWeekend")
                .containsExactlyElementsOf(today.datesUntil(today.plusDays(7))
                        .map(date ->
                                date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY)
                        .toList());
        assertThat(home().<List<String>>read("$.data.week[*].items[*].title")).containsExactly("첫날 면접", "토스 마감");
        assertThat(home().<List<Map<String, Object>>>read("$.data.week[0].items"))
                .containsExactly(Map.of(
                        "type", "SCHEDULE",
                        "startTime", "10:00",
                        "title", "첫날 면접",
                        "applicationId", applicationId.intValue()));
    }

    @Test
    @DisplayName("칸마다 3개까지 시간 순으로 주고 시간이 없는 항목은 뒤에 두며, 나머지는 moreCount 로 센다")
    void cellLimit() throws Exception {
        Long applicationId = savedPosting(userId, "토스", "서버", today.plusDays(1));
        addSchedule(applicationId, "시간 없음", today.plusDays(1), null);
        addSchedule(applicationId, "오후", today.plusDays(1), "14:00");
        addSchedule(applicationId, "오전", today.plusDays(1), "09:00");
        addSchedule(applicationId, "저녁", today.plusDays(1), "19:00");

        assertThat(home().<List<String>>read("$.data.week[1].items[*].title")).containsExactly("오전", "오후", "저녁");
        assertThat(home().<List<Integer>>read("$.data.week[*].moreCount")).containsExactly(0, 2, 0, 0, 0, 0, 0);
    }

    @Test
    @DisplayName("upcoming 은 가장 빠른 5개이고, applied 는 마감 줄에만 있다")
    void upcoming() throws Exception {
        Long preparingId = savedPosting(userId, "토스", "서버", today.plusDays(1));
        Long appliedId = savedPosting(userId, "카카오", "백엔드", today.plusDays(2));
        setStatus(appliedId, "APPLIED");
        addSchedule(preparingId, "첫째", today, "10:00");
        addSchedule(preparingId, "넷째", today.plusDays(3), "14:00");
        setStatus(savedPosting(userId, "네이버", "인프라", today.plusDays(4)), "INTERVIEW");
        addSchedule(preparingId, "여섯째", today.plusDays(5), "10:00");

        List<Map<String, Object>> upcoming = home().read("$.data.upcoming");

        assertThat(upcoming).extracting("title").containsExactly("첫째", "토스 서버", "카카오 백엔드", "넷째", "네이버 인프라");
        assertThat(upcoming).extracting("applied").containsExactly(null, false, true, null, true);
        assertThat(upcoming).extracting("scheduleKind").containsExactly("INTERVIEW", null, null, "INTERVIEW", null);
        assertThat(upcoming.getFirst())
                .containsOnlyKeys("type", "scheduleKind", "title", "date", "startTime", "applicationId", "applied")
                .containsEntry("type", "SCHEDULE")
                .containsEntry("date", today.toString())
                .containsEntry("startTime", "10:00")
                .containsEntry("applicationId", preparingId.intValue());
        assertThat(upcoming.get(1)).containsEntry("type", "DEADLINE").containsEntry("startTime", null);
    }

    @Test
    @DisplayName("headline 은 7일 안의 항목 수와 오늘 항목 수, 아직 시작하지 않은 가장 가까운 항목을 준다")
    void headline() throws Exception {
        Long applicationId = savedPosting(userId, "토스", "서버", today.plusDays(2));
        addSchedule(applicationId, "이미 시작", today, "00:00");
        addSchedule(applicationId, "곧 시작", today, "23:59:59");

        assertThat(home().<Map<String, Object>>read("$.data.headline.nextItem"))
                .isEqualTo(Map.of(
                        "type", "SCHEDULE",
                        "date", today.toString(),
                        "startTime", "23:59",
                        "title", "곧 시작",
                        "applicationId", applicationId.intValue()));
        assertThat(home().<Integer>read("$.data.headline.weekCount")).isEqualTo(3);
        assertThat(home().<Integer>read("$.data.headline.todayCount")).isEqualTo(2);
    }

    @Test
    @DisplayName("오늘 시작한 일정 뒤에 남은 것이 다른 날에 있으면 그것이 nextItem 이다")
    void nextItemSkipsStarted() throws Exception {
        Long applicationId = savedPosting(userId, "토스", "서버", today.plusDays(2));
        addSchedule(applicationId, "이미 시작", today, "00:00");

        assertThat(home().<String>read("$.data.headline.nextItem.title")).isEqualTo("토스 서버");
    }

    @Test
    @DisplayName("오늘 마감처럼 시간이 없는 항목은 아직 시작하지 않은 것으로 본다")
    void nextItemKeepsUntimed() throws Exception {
        Long applicationId = savedPosting(userId, "토스", "서버", today);
        addSchedule(applicationId, "이미 시작", today, "00:00");

        assertThat(home().<Map<String, Object>>read("$.data.headline.nextItem"))
                .containsEntry("type", "DEADLINE")
                .containsEntry("title", "토스 서버")
                .containsEntry("startTime", null);
    }

    @Test
    @DisplayName("남은 항목이 없으면 오늘 가장 늦게 시작한 일정이 nextItem 이다")
    void nextItemFallsBackToStarted() throws Exception {
        Long applicationId = savedPosting(userId, "토스", "서버", today.minusDays(1));
        addSchedule(applicationId, "먼저 시작", today, "00:00");
        addSchedule(applicationId, "나중 시작", today, "00:00:01");

        assertThat(home().<String>read("$.data.headline.nextItem.title")).isEqualTo("나중 시작");
    }

    @Test
    @DisplayName("7일 안에 항목이 없으면 nextItem 은 null 이다")
    void emptyHeadline() throws Exception {
        assertThat(home().<Object>read("$.data.headline.nextItem")).isNull();
        assertThat(home().<Integer>read("$.data.headline.weekCount")).isZero();
        assertThat(home().<Integer>read("$.data.headline.todayCount")).isZero();
    }

    @ParameterizedTest
    @DisplayName("최종 합격과 불합격인 지원의 일정과 마감은 week, upcoming, headline 에 없다")
    @ValueSource(strings = {"FINAL_PASSED", "REJECTED"})
    void finished(String finishedStatus) throws Exception {
        Long applicationId = savedPosting(userId, "토스", "서버", today.plusDays(1));
        addSchedule(applicationId, "끝난 면접", today, "23:59");
        setStatus(applicationId, finishedStatus);

        DocumentContext home = home();

        assertThat(home.<List<Object>>read("$.data.week[*].items[*]")).isEmpty();
        assertThat(home.<List<Integer>>read("$.data.week[*].moreCount")).containsOnly(0);
        assertThat(home.<List<Object>>read("$.data.upcoming")).isEmpty();
        assertThat(home.<Object>read("$.data.headline.nextItem")).isNull();
        assertThat(home.<Integer>read("$.data.headline.weekCount")).isZero();
        assertThat(home.<Integer>read("$.data.headline.todayCount")).isZero();
    }

    @Test
    @DisplayName("summary 의 일정 수는 끝난 지원의 것도 세고, statusCounts 는 0 도 준다")
    void summary() throws Exception {
        savedPosting(userId, "가", "준비 중 마감", today.plusDays(6));
        savedPosting(userId, "나", "7일 밖 마감", today.plusDays(7));
        setStatus(savedPosting(userId, "다", "지원한 마감", today.plusDays(1)), "APPLIED");
        setStatus(savedPosting(userId, "라", "서류 합격", today.plusDays(8)), "DOC_PASSED");
        Long interviewId = savedPosting(userId, "마", "면접", null);
        setStatus(interviewId, "INTERVIEW");
        Long rejectedId = savedPosting(userId, "바", "불합격", today.plusDays(1));
        setStatus(rejectedId, "REJECTED");
        addSchedule(interviewId, "면접 일정", today, "10:00");
        addSchedule(rejectedId, "불합격한 지원의 일정", today.plusDays(1), "10:00");
        addSchedule(interviewId, "7일 밖 일정", today.plusDays(7), "10:00");

        DocumentContext home = home();

        assertThat(home.<Map<String, Object>>read("$.data.summary"))
                .isEqualTo(Map.of(
                        "preparingCount", 2,
                        "inProgressCount", 3,
                        "deadlineWithin7DaysCount", 1,
                        "schedulesWithin7DaysCount", 2));
        assertThat(home.<Map<String, Object>>read("$.data.statusCounts"))
                .isEqualTo(Map.of(
                        "PREPARING", 2,
                        "APPLIED", 1,
                        "DOC_PASSED", 1,
                        "INTERVIEW", 1,
                        "FINAL_PASSED", 0,
                        "REJECTED", 1));
    }

    @Test
    @DisplayName("닉네임을 준다")
    void nickname() throws Exception {
        assertThat(home().<String>read("$.data.nickname")).isEqualTo("문서테스트");
    }

    @Test
    @DisplayName("다른 사용자의 일정과 지원은 나오지 않는다")
    void othersDataNeverLeaks() throws Exception {
        Long otherId = fixture.createUser();
        Long othersApplicationId = savedPosting(otherId, "당근", "백엔드", today.plusDays(1));
        addSchedule(othersApplicationId, "당근 면접", today, "23:59");
        DocumentContext home = home();

        assertThat(home.<Integer>read("$.data.headline.weekCount")).isZero();
        assertThat(home.<List<Object>>read("$.data.upcoming")).isEmpty();
        assertThat(home.<Integer>read("$.data.summary.preparingCount")).isZero();
        assertThat(home.<Integer>read("$.data.summary.schedulesWithin7DaysCount"))
                .isZero();
    }

    private Long savedPosting(Long ownerId, String companyName, String title, LocalDate deadline) {
        Long applicationId = fixture.addApplication(ownerId, companyName, title, "PREPARING");
        jdbc.update("update job_postings set deadline = ? where id = ?", deadline, postingIdOf(applicationId));
        return applicationId;
    }

    private void addSchedule(Long applicationId, String title, LocalDate date, String startTime) {
        jdbc.update(
                "insert into application_status_histories (application_id, status) values (?, 'APPLIED')",
                applicationId);
        jdbc.update(
                "insert into schedules (application_id, status_history_id, kind, title, schedule_date, start_time)"
                        + " select ?, max(id), 'INTERVIEW', ?, ?, ? from application_status_histories where application_id = ?",
                applicationId,
                title,
                date,
                startTime,
                applicationId);
    }

    private void setStatus(Long applicationId, String status) {
        jdbc.update("update applications set status = ? where id = ?", status, applicationId);
    }

    private Long postingIdOf(Long applicationId) {
        return jdbc.queryForObject("select posting_id from applications where id = ?", Long.class, applicationId);
    }

    private DocumentContext home() throws Exception {
        String body = mockMvc.perform(get("/api/v1/home")
                        .with(authentication(
                                new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.parse(body);
    }
}
