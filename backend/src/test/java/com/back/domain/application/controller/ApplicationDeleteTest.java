package com.back.domain.application.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@AutoConfigureMockMvc
class ApplicationDeleteTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactionTemplate;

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
    @DisplayName("미리 보기는 이 지원과 함께 지워질 것의 개수를 종류마다 준다")
    void preview() throws Exception {
        Long applicationId = application("APPLIED");
        Long slotId = fixture.attach(applicationId, "RESUME", version("RESUME"));
        fixture.attach(applicationId, "PORTFOLIO", version("PORTFOLIO"));
        Long submittedFileId = fixture.addFile(userId);
        fixture.addApplicationVersion(slotId, 2, fixture.addFile(userId));
        fixture.addApplicationVersion(slotId, 3, fixture.addFile(userId));
        fixture.addApplicationVersion(slotId, 4, submittedFileId);
        fixture.submit(applicationId, "RESUME", submittedFileId);
        addSchedules(applicationId, 4);
        addAnalyses(applicationId, 5);
        applicationWithOneOfEach();

        String response = body(preview(applicationId).andExpect(status().isOk()));

        assertThat(JsonPath.<Map<String, Integer>>read(response, "$.data"))
                .isEqualTo(Map.of(
                        "attachedDocumentCount", 2,
                        "applicationVersionCount", 3,
                        "scheduleCount", 4,
                        "historyCount", 1,
                        "analysisCount", 5,
                        "exclusiveFileCount", 3));
    }

    @Test
    @DisplayName("미리 보기의 파일 수는 실제로 지워진 파일 수와 같다. 내 문서나 다른 지원이 함께 쓰는 파일은 세지 않는다")
    void previewMatchesDeletedFiles() throws Exception {
        Long applicationId = application("APPLIED");
        Long slotId = fixture.attach(applicationId, "RESUME", version("RESUME"));
        Long documentFileId = fixture.fileIdOf(version("PORTFOLIO"));
        Long otherPostingVersionFileId = fixture.addFile(userId);
        Long otherSubmittedFileId = fixture.addFile(userId);
        fixture.addApplicationVersion(slotId, 2, fixture.addFile(userId));
        fixture.addApplicationVersion(slotId, 3, documentFileId);
        fixture.addApplicationVersion(slotId, 4, otherPostingVersionFileId);
        fixture.addApplicationVersion(slotId, 5, otherSubmittedFileId);
        fixture.submit(applicationId, "RESUME", fixture.addFile(userId));
        Long otherApplicationId = application("APPLIED");
        fixture.addApplicationVersion(
                fixture.attach(otherApplicationId, "RESUME", version("RESUME")), 2, otherPostingVersionFileId);
        fixture.submit(otherApplicationId, "RESUME", otherSubmittedFileId);
        int filesBefore = fixture.count("stored_files");

        preview(applicationId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.exclusiveFileCount").value(2));
        deleteApplication(applicationId).andExpect(status().isNoContent());

        assertThat(filesBefore - fixture.count("stored_files")).isEqualTo(2);
    }

    @Test
    @DisplayName("지우면 목록과 상세에서 사라지고, 그 공고를 다시 담을 수 있다")
    void deleteApplication() throws Exception {
        Long postingId = postingIdOf(fixture.addApplication(fixture.createUser(), "회사", "공고", "PREPARING"));
        Integer applicationId =
                JsonPath.read(body(savePosting(postingId).andExpect(status().isCreated())), "$.data.id");

        deleteApplication(applicationId.longValue()).andExpect(status().isNoContent());

        perform(get("/api/v1/applications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        perform(get("/api/v1/applications/{id}", applicationId)).andExpect(status().isNotFound());
        savePosting(postingId).andExpect(status().isCreated());
    }

    @Test
    @DisplayName("이 지원에서만 쓰던 공고 안 버전과 제출본의 파일은 지워지고, 내 문서와 내 문서가 함께 쓰는 파일은 남는다")
    void deleteFiles() throws Exception {
        Long applicationId = application("APPLIED");
        Long sourceVersionId = version("RESUME");
        Long slotId = fixture.attach(applicationId, "RESUME", sourceVersionId);
        Long postingVersionFileId = fixture.addFile(userId);
        Long submittedFileId = fixture.addFile(userId);
        Long sharedFileId = fixture.fileIdOf(version("PORTFOLIO"));
        fixture.addApplicationVersion(slotId, 2, postingVersionFileId);
        fixture.addApplicationVersion(slotId, 3, sharedFileId);
        fixture.submit(applicationId, "RESUME", submittedFileId);
        String postingVersionKey = fixture.storageKeyOf(postingVersionFileId);
        String submittedKey = fixture.storageKeyOf(submittedFileId);

        deleteApplication(applicationId).andExpect(status().isNoContent());

        assertThat(fixture.fileExists(postingVersionFileId)).isFalse();
        assertThat(fixture.fileExists(submittedFileId)).isFalse();
        assertThat(fixture.isDeletionRequested(postingVersionKey)).isTrue();
        assertThat(fixture.isDeletionRequested(submittedKey)).isTrue();
        assertThat(fixture.fileExists(fixture.fileIdOf(sourceVersionId))).isTrue();
        assertThat(fixture.fileExists(sharedFileId)).isTrue();
        assertThat(fixture.count("documents")).isEqualTo(2);
    }

    @Test
    @DisplayName("다른 지원의 제출 기록도 쓰는 파일은 남는다")
    void keepFileOfOtherApplication() throws Exception {
        Long applicationId = application("APPLIED");
        Long fileId = fixture.addFile(userId);
        fixture.submit(applicationId, "RESUME", fileId);
        fixture.submit(application("APPLIED"), "RESUME", fileId);

        deleteApplication(applicationId).andExpect(status().isNoContent());

        assertThat(fixture.fileExists(fileId)).isTrue();
    }

    @Test
    @DisplayName("진행 기록, 제출 기록, 붙인 문서의 연결, 공고 안 버전, 일정, 분석, 알림이 함께 지워지고 다른 지원의 것은 남는다")
    void deleteConnectedRows() throws Exception {
        Long applicationId = applicationWithOneOfEach();
        Long otherApplicationId = applicationWithOneOfEach();

        deleteApplication(applicationId).andExpect(status().isNoContent());

        assertThat(connectedRowCounts(applicationId).values()).containsOnly(0L);
        assertThat(connectedRowCounts(otherApplicationId).values()).containsOnly(1L);
    }

    @Test
    @DisplayName("없는 지원과 다른 사용자의 지원은 404 이고 아무것도 지워지지 않는다")
    void notFound() throws Exception {
        Long othersApplicationId = fixture.addApplication(fixture.createUser(), "회사", "공고", "PREPARING");

        for (Long applicationId : List.of(othersApplicationId, 999_999_999L)) {
            preview(applicationId)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
            deleteApplication(applicationId)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
        assertThat(fixture.count("applications")).isEqualTo(1);
    }

    @Test
    @DisplayName("삭제 요청이 동시에 두 번 오면 하나는 204, 나머지는 404 다")
    void deleteTogether() throws Exception {
        Long applicationId = application("PREPARING");
        Callable<Integer> request =
                () -> deleteApplication(applicationId).andReturn().getResponse().getStatus();

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> responses = transactionTemplate.execute(tx -> {
                jdbc.queryForList("select id from applications where id = ? for update", applicationId);
                List<Future<Integer>> futures = List.of(executor.submit(request), executor.submit(request));
                sleepOneSecond();
                return futures;
            });
            assertThat(List.of(responses.get(0).get(), responses.get(1).get())).containsExactlyInAnyOrder(204, 404);
        }
    }

    private static void sleepOneSecond() {
        try {
            Thread.sleep(Duration.ofSeconds(1));
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private Long applicationWithOneOfEach() {
        Long applicationId = application("APPLIED");
        Long slotId = fixture.attach(applicationId, "RESUME", version("RESUME"));
        Long fileId = fixture.addFile(userId);
        fixture.addApplicationVersion(slotId, 2, fileId);
        fixture.submit(applicationId, "RESUME", fileId);
        addSchedules(applicationId, 1);
        addAnalyses(applicationId, 1);
        jdbc.update(
                "insert into notifications (user_id, type, title, application_id) values (?, 'DEADLINE', '마감', ?)",
                userId,
                applicationId);
        return applicationId;
    }

    private void addSchedules(Long applicationId, int count) {
        for (int i = 0; i < count; i++) {
            jdbc.update(
                    "insert into schedules (application_id, status_history_id, kind, title, schedule_date)"
                            + " select application_id, id, 'INTERVIEW', '면접', '2026-12-24'"
                            + " from application_status_histories where application_id = ?",
                    applicationId);
        }
    }

    private void addAnalyses(Long applicationId, int count) {
        for (int i = 0; i < count; i++) {
            jdbc.update(
                    "insert into tailored_analyses (user_id, posting_id, application_id, bundle_key, status)"
                            + " select user_id, posting_id, id, ?, 'UNAVAILABLE' from applications where id = ?",
                    "0".repeat(64),
                    applicationId);
        }
    }

    private Map<String, Object> connectedRowCounts(Long applicationId) {
        return jdbc.queryForMap("""
                select
                    (select count(*) from application_status_histories where application_id = a.id) as histories,
                    (select count(*) from submitted_documents s
                        join application_status_histories h on h.id = s.status_history_id
                        where h.application_id = a.id) as submitted_documents,
                    (select count(*) from application_documents where application_id = a.id) as documents,
                    (select count(*) from application_document_versions v
                        join application_documents d on d.id = v.application_document_id
                        where d.application_id = a.id) as posting_versions,
                    (select count(*) from schedules where application_id = a.id) as schedules,
                    (select count(*) from tailored_analyses where application_id = a.id) as analyses,
                    (select count(*) from notifications where application_id = a.id) as notifications
                from (select ? as id) a
                """, applicationId);
    }

    private Long application(String status) {
        return fixture.addApplication(userId, "회사", "공고", status);
    }

    private Long version(String docType) {
        return fixture.addVersion(fixture.addDocument(userId, docType, "문서"), 1, null, null);
    }

    private Long postingIdOf(Long applicationId) {
        return jdbc.queryForObject("select posting_id from applications where id = ?", Long.class, applicationId);
    }

    private ResultActions savePosting(Long postingId) throws Exception {
        return perform(post("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"postingId\": %d}".formatted(postingId)));
    }

    private ResultActions preview(Long applicationId) throws Exception {
        return perform(get("/api/v1/applications/{id}/delete-preview", applicationId));
    }

    private ResultActions deleteApplication(Long applicationId) throws Exception {
        return perform(delete("/api/v1/applications/{id}", applicationId));
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
