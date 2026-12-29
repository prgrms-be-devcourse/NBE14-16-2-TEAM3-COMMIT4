package com.back.domain.application.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@IntegrationTest
@AutoConfigureMockMvc
class ApplicationDetailTest {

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
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("진행 단계는 시간 순서로 나오고, 줄마다 제출한 문서가 있으며, 현재 상태 줄에만 isCurrent 가 true 다")
    void timeline() throws Exception {
        Long applicationId = saveApplicationThroughApi();
        fixture.attach(applicationId, "RESUME", version("RESUME", "이력서", 3));
        changeStatus(applicationId, "APPLIED");
        changeStatus(applicationId, "INTERVIEW");

        String response = body(detail(applicationId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(applicationId))
                .andExpect(jsonPath("$.data.status").value("INTERVIEW"))
                .andExpect(jsonPath("$.data.deadlineAlertOn").value(true)));

        assertThat(JsonPath.<List<String>>read(response, "$.data.timeline[*].status"))
                .containsExactly("PREPARING", "APPLIED", "INTERVIEW");
        assertThat(JsonPath.<List<Boolean>>read(response, "$.data.timeline[*].isCurrent"))
                .containsExactly(false, false, true);
        assertThat(JsonPath.<List<Object>>read(response, "$.data.timeline[*].submittedDocuments"))
                .containsExactly(
                        List.of(),
                        List.of(Map.of("docType", "RESUME", "label", "이력서 v3", "fileName", "v3.pdf")),
                        List.of());
    }

    @Test
    @DisplayName("일정은 달린 진행 단계 줄에 날짜 순으로 나온다. 같은 날은 시간 순이고 시간이 없는 일정은 뒤에 온다")
    void schedules() throws Exception {
        Long applicationId = saveApplicationThroughApi();
        addScheduleToLatestHistory(applicationId, "ETC", "서류 준비", "2026-12-10", null, null);
        fixture.attach(applicationId, "RESUME", version("RESUME", "이력서", 1));
        changeStatus(applicationId, "INTERVIEW");
        addScheduleToLatestHistory(applicationId, "INTERVIEW", "2차 면접", "2026-12-24", "09:00", null);
        addScheduleToLatestHistory(applicationId, "ETC", "시간 없음", "2026-12-23", null, null);
        addScheduleToLatestHistory(applicationId, "INTERVIEW", "1차 면접", "2026-12-23", "14:00", "15:00");
        Integer codingTestId =
                addScheduleToLatestHistory(applicationId, "CODING_TEST", "코딩 테스트", "2026-12-23", "09:30", "11:00");
        addScheduleToLatestHistory(saveApplicationThroughApi(), "ETC", "다른 지원의 일정", "2026-12-23", null, null);

        String response = body(detail(applicationId).andExpect(status().isOk()));

        assertThat(JsonPath.<List<String>>read(response, "$.data.timeline[0].schedules[*].title"))
                .containsExactly("서류 준비");
        assertThat(JsonPath.<List<String>>read(response, "$.data.timeline[1].schedules[*].title"))
                .containsExactly("코딩 테스트", "1차 면접", "시간 없음", "2차 면접");
        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.timeline[1].schedules[0]"))
                .isEqualTo(Map.of(
                        "id", codingTestId,
                        "kind", "CODING_TEST",
                        "title", "코딩 테스트",
                        "date", "2026-12-23",
                        "startTime", "09:30",
                        "endTime", "11:00",
                        "hasOverlap", false));
        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.timeline[1].schedules[2]"))
                .containsEntry("startTime", null)
                .containsEntry("endTime", null);
    }

    @Test
    @DisplayName("documentsLocked 는 준비 중이면 false, 아니면 true 다")
    void documentsLocked() throws Exception {
        detail(application("PREPARING"))
                .andExpect(jsonPath("$.data.documentsLocked").value(false));
        detail(application("REJECTED"))
                .andExpect(jsonPath("$.data.documentsLocked").value(true));
    }

    @Test
    @DisplayName("붙인 문서마다 출발 버전과 공고 안 버전을 최신 순으로 주고, 붙이지 않은 종류는 null 이다")
    void documents() throws Exception {
        Long applicationId = application("PREPARING");
        Long resumeId = fixture.addDocument(userId, "RESUME", "백엔드 이력서");
        Long resumeVersionId = fixture.addVersion(resumeId, 3, null, null);
        Long slotId = fixture.attach(applicationId, "RESUME", resumeVersionId);
        fixture.addApplicationVersion(slotId, 2, fixture.addFile(userId));
        fixture.addApplicationVersion(slotId, 3, fixture.addFile(userId));
        fixture.attach(applicationId, "PORTFOLIO", version("PORTFOLIO", "포트폴리오", 1));

        String response = body(detail(applicationId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documents.RESUME.documentId").value(resumeId))
                .andExpect(jsonPath("$.data.documents.RESUME.documentName").value("백엔드 이력서"))
                .andExpect(jsonPath("$.data.documents.RESUME.sourceVersion.id").value(resumeVersionId))
                .andExpect(jsonPath("$.data.documents.RESUME.sourceVersion.versionNo")
                        .value(3))
                .andExpect(
                        jsonPath("$.data.documents.RESUME.versions[0].fileName").value("file.pdf"))
                .andExpect(jsonPath("$.data.documents.PORTFOLIO.documentName").value("포트폴리오"))
                .andExpect(jsonPath("$.data.documents.PORTFOLIO.versions").isEmpty()));

        assertThat(JsonPath.<List<Integer>>read(response, "$.data.documents.RESUME.versions[*].versionNo"))
                .containsExactly(3, 2);
        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.documents"))
                .containsOnlyKeys("RESUME", "PORTFOLIO", "COVER_LETTER")
                .containsEntry("COVER_LETTER", null);
    }

    @Test
    @DisplayName("공고 요약은 공고 목록과 같은 모양이다")
    void posting() throws Exception {
        Long applicationId = application("APPLIED");
        jdbc.update(
                "insert into job_posting_skills (posting_id, skill_id) select ?, id from skills order by id limit 2",
                postingIdOf(applicationId));
        String list = body(perform(get("/api/v1/postings").param("view", "SAVED")));

        String response = body(detail(applicationId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.posting.skills.length()").value(2))
                .andExpect(jsonPath("$.data.posting.myApplication.id").value(applicationId)));

        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.posting"))
                .isEqualTo(JsonPath.read(list, "$.data.items[0]"));
    }

    @Test
    @DisplayName("마감된 공고도 요약이 나온다")
    void closedPosting() throws Exception {
        Long applicationId = application("APPLIED");
        jdbc.update(
                "update job_postings set status = 'CLOSED', deadline = '2020-01-01' where id = ?",
                postingIdOf(applicationId));

        detail(applicationId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.posting.title").value("공고"))
                .andExpect(jsonPath("$.data.posting.status").value("CLOSED"));
    }

    @Test
    @DisplayName("회사 요청으로 내린 공고의 요약은 칸 이름은 그대로이고 회사 이름, 제목, 마감일, id, 내 지원 말고는 비어 있다")
    void takenDownPosting() throws Exception {
        Long applicationId = application("APPLIED");
        Long postingId = postingIdOf(applicationId);
        jdbc.update(
                "update companies set logo_url = 'https://example.com/logo.png', company_size = 'STARTUP'"
                        + " where id = (select company_id from job_postings where id = ?)",
                postingId);
        jdbc.update(
                "update job_postings set job_category = 'BACKEND', experience = '경력', min_career_years = 3,"
                        + " max_career_years = 5, deadline = '2030-01-31', region_id = (select min(id) from regions)"
                        + " where id = ?",
                postingId);
        jdbc.update(
                "insert into job_posting_skills (posting_id, skill_id) select ?, id from skills order by id limit 2",
                postingId);
        Map<String, Object> before =
                JsonPath.read(body(detail(applicationId).andExpect(status().isOk())), "$.data.posting");

        // 내린 공고 표시만 하고 다른 값은 남겨, 응답이 직접 비우는지 본다.
        jdbc.update("update job_postings set source_url = concat('removed:', id) where id = ?", postingId);
        Map<String, Object> after =
                JsonPath.read(body(detail(applicationId).andExpect(status().isOk())), "$.data.posting");

        assertThat(after.keySet()).isEqualTo(before.keySet());
        assertThat(after).isEqualTo(JsonPath.read("""
                        {"id": %d,
                         "company": {"id": null, "name": "회사", "logoUrl": null, "companySize": null},
                         "title": "공고",
                         "jobCategory": null, "experience": null, "minCareerYears": null, "maxCareerYears": null,
                         "region": null, "skills": [], "deadline": "2030-01-31", "status": null, "sourceType": null,
                         "isNew": false, "sourceRemoved": false,
                         "myApplication": {"id": %d, "status": "APPLIED"}, "recommendation": null}
                        """.formatted(postingId, applicationId), "$"));
    }

    @Test
    @DisplayName("이 지원의 분석만 최신 순으로 나오고, 분석하지 못한 결과는 일치율과 판정이 null 이다")
    void analyses() throws Exception {
        Long applicationId = application("APPLIED");
        Long postingId = postingIdOf(applicationId);
        Integer doneId = addAnalysis(userId, postingId, applicationId, "DONE", "75.00", "GOOD");
        Integer unavailableId = addAnalysis(userId, postingId, applicationId, "UNAVAILABLE", null, null);
        addAnalysis(fixture.createUser(), postingId, null, "DONE", "10.00", "NEEDS_WORK");
        Long otherApplicationId = application("APPLIED");
        addAnalysis(userId, postingIdOf(otherApplicationId), otherApplicationId, "DONE", "20.00", "NEEDS_WORK");

        String response = body(detail(applicationId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.analyses[1].requiredMatchRate").value(75.0))
                .andExpect(jsonPath("$.data.analyses[1].verdict").value("GOOD")));

        assertThat(JsonPath.<List<Integer>>read(response, "$.data.analyses[*].id"))
                .containsExactly(unavailableId, doneId);
        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.analyses[0]"))
                .containsEntry("requiredMatchRate", null)
                .containsEntry("verdict", null);
        assertThat(OffsetDateTime.parse(JsonPath.read(response, "$.data.analyses[0].createdAt")))
                .isCloseTo(OffsetDateTime.now(), within(1, ChronoUnit.MINUTES));
    }

    @Test
    @DisplayName("없는 지원과 다른 사용자의 지원은 404 다")
    void notFound() throws Exception {
        Long othersApplicationId = fixture.addApplication(fixture.createUser(), "회사", "공고", "PREPARING");

        for (Long applicationId : List.of(othersApplicationId, 999_999_999L)) {
            detail(applicationId)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
    }

    @Test
    @DisplayName("상태 바꾸기의 응답은 지원 상세와 같다")
    void changeStatusResponse() throws Exception {
        Long applicationId = saveApplicationThroughApi();
        fixture.attach(applicationId, "RESUME", version("RESUME", "이력서", 3));

        String changed = body(changeStatus(applicationId, "APPLIED")
                .andExpect(jsonPath("$.data.posting.title").value("공고"))
                .andExpect(jsonPath("$.data.posting.myApplication.status").value("APPLIED"))
                .andExpect(jsonPath("$.data.documents.RESUME.documentName").value("이력서")));

        assertThat(JsonPath.<Map<String, Object>>read(changed, "$.data"))
                .isEqualTo(JsonPath.read(body(detail(applicationId)), "$.data"));
    }

    private Long application(String status) {
        return fixture.addApplication(userId, "회사", "공고", status);
    }

    private Long saveApplicationThroughApi() throws Exception {
        Long othersApplicationId = fixture.addApplication(fixture.createUser(), "회사", "공고", "PREPARING");
        Integer id = JsonPath.read(
                body(perform(post("/api/v1/applications")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content("{\"postingId\": %d}".formatted(postingIdOf(othersApplicationId))))
                        .andExpect(status().isCreated())),
                "$.data.id");
        return id.longValue();
    }

    private Integer addScheduleToLatestHistory(
            Long applicationId, String kind, String title, String date, String startTime, String endTime) {
        jdbc.update(
                "insert into schedules (application_id, status_history_id, kind, title, schedule_date, start_time, end_time)"
                        + " select ?, max(id), ?, ?, ?, ?, ? from application_status_histories where application_id = ?",
                applicationId,
                kind,
                title,
                date,
                startTime,
                endTime,
                applicationId);
        return jdbc.queryForObject(
                "select max(id) from schedules where application_id = ?", Integer.class, applicationId);
    }

    private Integer addAnalysis(
            Long ownerId, Long postingId, Long applicationId, String status, String matchRate, String verdict) {
        jdbc.update(
                "insert into tailored_analyses"
                        + " (user_id, posting_id, application_id, bundle_key, status, required_match_rate, verdict)"
                        + " values (?, ?, ?, ?, ?, ?, ?)",
                ownerId,
                postingId,
                applicationId,
                "0".repeat(64),
                status,
                matchRate,
                verdict);
        return jdbc.queryForObject("select max(id) from tailored_analyses", Integer.class);
    }

    private Long postingIdOf(Long applicationId) {
        return jdbc.queryForObject("select posting_id from applications where id = ?", Long.class, applicationId);
    }

    private Long version(String docType, String documentName, int versionNo) {
        return fixture.addVersion(fixture.addDocument(userId, docType, documentName), versionNo, null, null);
    }

    private ResultActions changeStatus(Long applicationId, String status) throws Exception {
        return perform(patch("/api/v1/applications/{id}/status", applicationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"%s\"}".formatted(status)))
                .andExpect(status().isOk());
    }

    private ResultActions detail(Long applicationId) throws Exception {
        return perform(get("/api/v1/applications/{id}", applicationId));
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
