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
import org.junit.jupiter.params.provider.CsvSource;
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
    @DisplayName("문서와 지원이 없으면 첫 방문이고, 시작 안내의 네 단계가 모두 남아 있다")
    void firstVisit() throws Exception {
        DocumentContext home = home();

        assertThat(home.<String>read("$.data.nickname")).isEqualTo("문서테스트");
        assertThat(home.<Boolean>read("$.data.isFirstVisit")).isTrue();
        assertThat(home.<Boolean>read("$.data.onboarding.show")).isTrue();
        assertThat(home.<Integer>read("$.data.onboarding.doneCount")).isZero();
        assertThat(home.<List<String>>read("$.data.onboarding.steps[*].key"))
                .containsExactly("UPLOAD_RESUME", "CAREER_PROFILE", "SAVE_POSTING", "ADD_SCHEDULE");
        assertThat(home.<List<Boolean>>read("$.data.onboarding.steps[*].done")).containsOnly(false);
        assertThat(home.<List<String>>read("$.data.onboarding.steps[*].blockedReason"))
                .containsExactly(null, null, null, "NO_SAVED_POSTING");
    }

    @Test
    @DisplayName("문서나 지원 가운데 하나만 있으면 시작 안내는 보이고, 이력서가 아닌 문서는 이력서 단계를 채우지 않는다")
    void onboardingWithOneOfTwo() throws Exception {
        fixture.addDocument(userId, "PORTFOLIO", "포트폴리오");

        DocumentContext withDocument = home();
        savedPosting(userId, "토스", "서버", null);
        jdbc.update("delete from documents where user_id = ?", userId);
        DocumentContext withApplication = home();

        for (DocumentContext home : List.of(withDocument, withApplication)) {
            assertThat(home.<Boolean>read("$.data.isFirstVisit")).isFalse();
            assertThat(home.<Boolean>read("$.data.onboarding.show")).isTrue();
        }
        assertThat(withDocument.<List<Boolean>>read("$.data.onboarding.steps[*].done"))
                .containsExactly(false, false, false, false);
        assertThat(withApplication.<List<Boolean>>read("$.data.onboarding.steps[*].done"))
                .containsExactly(false, false, true, false);
        assertThat(withApplication.<List<String>>read("$.data.onboarding.steps[*].blockedReason"))
                .containsOnlyNulls();
    }

    @Test
    @DisplayName("이력서, 커리어 프로필, 담은 공고, 일정이 있으면 네 단계가 끝나고 시작 안내를 감춘다")
    void onboardingDone() throws Exception {
        fixture.addDocument(userId, "RESUME", "이력서");
        fillProfile();
        Long applicationId = savedPosting(userId, "토스", "서버", null);
        addSchedule(applicationId, "지난 면접", today.minusDays(30), null);

        DocumentContext home = home();

        assertThat(home.<Boolean>read("$.data.onboarding.show")).isFalse();
        assertThat(home.<Integer>read("$.data.onboarding.doneCount")).isEqualTo(4);
        assertThat(home.<List<Boolean>>read("$.data.onboarding.steps[*].done")).containsOnly(true);
    }

    @Test
    @DisplayName("recommendations 는 점수가 높은 4개이고, 같으면 먼저 생긴 공고가 앞이다")
    void recommendations() throws Exception {
        fillProfile();
        setBaseResume();
        Long low = recommendedPosting("70.00");
        Long tiedFirst = recommendedPosting("80.00");
        Long top = recommendedPosting("90.00");
        Long tiedSecond = recommendedPosting("80.00");
        recommendedPosting("60.00");

        DocumentContext home = home();

        assertThat(home.<List<Integer>>read("$.data.recommendations.items[*].id"))
                .containsExactly(top.intValue(), tiedFirst.intValue(), tiedSecond.intValue(), low.intValue());
        assertThat(home.<Map<String, Object>>read("$.data.recommendations.items[0]"))
                .containsKeys("title", "company", "deadline", "skills", "region", "myApplication");
        assertThat(home.<Object>read("$.data.recommendations.unavailableReason"))
                .isNull();
    }

    @Test
    @DisplayName("닫힌 공고, 마감이 지난 공고, 원문이나 회사 요청으로 내린 공고, 추천 아닌 공고는 추천에서 뺀다")
    void recommendationFilters() throws Exception {
        fillProfile();
        setBaseResume();
        Long dueToday = recommendedPosting("10.00");
        jdbc.update("update job_postings set deadline = ? where id = ?", today, dueToday);
        Long closed = recommendedPosting("90.00");
        jdbc.update("update job_postings set status = 'CLOSED' where id = ?", closed);
        Long expired = recommendedPosting("90.00");
        jdbc.update("update job_postings set deadline = ? where id = ?", today.minusDays(1), expired);
        Long removed = recommendedPosting("90.00");
        jdbc.update("update job_postings set source_removed_at = now() where id = ?", removed);
        Long takenDown = recommendedPosting("90.00");
        jdbc.update("update job_postings set source_url = concat('removed:', id) where id = ?", takenDown);
        Long notRecommended = recommendedPosting("90.00");
        jdbc.update("update recommendation_scores set is_recommended = false where posting_id = ?", notRecommended);

        assertThat(home().<List<Integer>>read("$.data.recommendations.items[*].id"))
                .containsExactly(dueToday.intValue());
    }

    @Test
    @DisplayName("conditionText 는 추천에 쓴 직무, 연차, 지역을 이어 붙인 한 줄이다")
    void conditionText() throws Exception {
        fillProfile();
        setBaseResume();
        assertThat(conditionTextOf(home())).isEqualTo("백엔드 · 신입");

        jdbc.update("update career_profiles set career_years = 3 where user_id = ?", userId);
        addJobCategories("FRONTEND");
        addRegions("서울", "원격");
        assertThat(conditionTextOf(home())).isEqualTo("백엔드, 프론트엔드 · 경력 3년 · 서울, 원격");
    }

    @Test
    @DisplayName("conditionText 는 직무와 지역을 앞의 2개까지만 적고 나머지는 개수로 줄인다")
    void conditionTextShortened() throws Exception {
        fillProfile();
        setBaseResume();
        addJobCategories("FRONTEND", "MOBILE", "DATA", "INFRA");
        addRegions("서울", "부산", "대구");

        assertThat(conditionTextOf(home())).isEqualTo("백엔드, 프론트엔드 외 3개 · 신입 · 서울, 부산 외 1개");
    }

    @ParameterizedTest
    @CsvSource({"HR_ADMIN, 인사·총무", "ENGINEERING, 연구·공학", "PUBLIC_WELFARE, 공공·복지"})
    @DisplayName("conditionText 는 두 분야를 묶은 직무 이름을 가운뎃점으로 나눠 적는다")
    void conditionTextCombinedJobCategory(String jobCategory, String name) throws Exception {
        fillProfile();
        setBaseResume();
        addJobCategories(jobCategory);

        assertThat(conditionTextOf(home())).isEqualTo("백엔드, " + name + " · 신입");
    }

    @Test
    @DisplayName("추천을 계산할 수 없으면 conditionText 는 null 이다")
    void conditionTextUnavailable() throws Exception {
        assertThat(conditionTextOf(home())).isNull();

        fillProfile();
        assertThat(conditionTextOf(home())).isNull();
    }

    @Test
    @DisplayName("unavailableReason 은 커리어 프로필, 베이스 이력서, 추천 없음 순서로 먼저 해당하는 것이다")
    void unavailableReason() throws Exception {
        Long postingId = recommendedPosting("90.00");
        DocumentContext nothing = home();

        fillProfile();
        Long portfolioId = fixture.addDocument(userId, "PORTFOLIO", "포트폴리오");
        fixture.setBase(userId, "PORTFOLIO", fixture.addVersion(portfolioId, 1, null, "본문"));
        DocumentContext withoutResume = home();

        setBaseResume();
        jdbc.update("delete from recommendation_scores where posting_id = ?", postingId);
        DocumentContext withoutScores = home();

        assertThat(nothing.<String>read("$.data.recommendations.unavailableReason"))
                .isEqualTo("CAREER_PROFILE_REQUIRED");
        assertThat(nothing.<List<Object>>read("$.data.recommendations.items")).isEmpty();
        assertThat(withoutResume.<String>read("$.data.recommendations.unavailableReason"))
                .isEqualTo("BASE_RESUME_REQUIRED");
        assertThat(withoutResume.<List<Object>>read("$.data.recommendations.items"))
                .isEmpty();
        assertThat(withoutScores.<String>read("$.data.recommendations.unavailableReason"))
                .isEqualTo("NO_RECOMMENDATIONS");
    }

    @Test
    @DisplayName("다른 사용자의 일정, 지원, 문서, 프로필, 추천과 다른 사용자가 가져온 공고는 나오지 않는다")
    void othersDataNeverLeaks() throws Exception {
        Long otherId = fixture.createUser();
        Long othersApplicationId = savedPosting(otherId, "당근", "백엔드", today.plusDays(1));
        addSchedule(othersApplicationId, "당근 면접", today, "23:59");
        fixture.addDocument(otherId, "RESUME", "남의 이력서");
        jdbc.update("insert into career_profiles (user_id, career_years) values (?, 3)", otherId);
        Long othersRecommended = recommendedPosting("90.00");
        jdbc.update("update recommendation_scores set user_id = ? where posting_id = ?", otherId, othersRecommended);
        Long othersImport = recommendedPosting("80.00");
        jdbc.update(
                "update job_postings set source_type = 'USER', owner_user_id = ? where id = ?", otherId, othersImport);
        fillProfile();
        DocumentContext home = home();
        setBaseResume();
        DocumentContext withResume = home();

        assertThat(home.<Boolean>read("$.data.isFirstVisit")).isTrue();
        assertThat(home.<List<Boolean>>read("$.data.onboarding.steps[*].done"))
                .containsExactly(false, true, false, false);
        assertThat(home.<Integer>read("$.data.headline.weekCount")).isZero();
        assertThat(home.<List<Object>>read("$.data.upcoming")).isEmpty();
        assertThat(home.<Integer>read("$.data.summary.preparingCount")).isZero();
        assertThat(home.<Integer>read("$.data.summary.schedulesWithin7DaysCount"))
                .isZero();
        assertThat(withResume.<String>read("$.data.recommendations.conditionText"))
                .isEqualTo("백엔드 · 신입");
        assertThat(withResume.<List<Object>>read("$.data.recommendations.items"))
                .isEmpty();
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

    private void fillProfile() {
        jdbc.update("insert into career_profiles (user_id, career_years) values (?, 0)", userId);
        jdbc.update("insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')", userId);
        jdbc.update("insert into career_profile_skills (user_id, skill_id) select ?, min(id) from skills", userId);
    }

    private void addJobCategories(String... jobCategories) {
        for (String jobCategory : jobCategories) {
            jdbc.update(
                    "insert into career_profile_job_categories (user_id, job_category) values (?, ?)",
                    userId,
                    jobCategory);
        }
    }

    private void addRegions(String... names) {
        for (String name : names) {
            jdbc.update(
                    "insert into career_profile_regions (user_id, region_id) select ?, id from regions where name = ?",
                    userId,
                    name);
        }
    }

    private void setBaseResume() {
        Long documentId = fixture.addDocument(userId, "RESUME", "이력서");
        fixture.setBase(userId, "RESUME", fixture.addVersion(documentId, 1, null, "본문"));
    }

    private Long recommendedPosting(String totalScore) {
        Long postingId = postingIdOf(savedPosting(fixture.createUser(), "회사", "추천 공고", null));
        jdbc.update(
                "insert into recommendation_scores (user_id, posting_id, required_score, preferred_score, talent_score,"
                        + " total_score, is_recommended) values (?, ?, 0, 0, 0, ?, true)",
                userId,
                postingId,
                totalScore);
        return postingId;
    }

    private Long postingIdOf(Long applicationId) {
        return jdbc.queryForObject("select posting_id from applications where id = ?", Long.class, applicationId);
    }

    private static String conditionTextOf(DocumentContext home) {
        return home.read("$.data.recommendations.conditionText");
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
