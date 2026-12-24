package com.back.domain.application.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
class ApplicationDocumentTest {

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
    @DisplayName("빈 칸에 붙이면 200 으로 문서 이름과 출발 버전을 주고, 지원 목록에 나온다")
    void attach() throws Exception {
        Long applicationId = application("PREPARING");
        Long documentId = fixture.addDocument(userId, "RESUME", "백엔드 이력서");
        Long versionId = fixture.addVersion(documentId, 3, null, null);

        String response = body(attach(applicationId, "RESUME", versionId).andExpect(status().isOk()));

        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data"))
                .isEqualTo(Map.of(
                        "documentId", documentId.intValue(),
                        "documentName", "백엔드 이력서",
                        "sourceVersion", Map.of("id", versionId.intValue(), "versionNo", 3),
                        "versions", List.of()));
        assertThat(listedDocument("RESUME")).isEqualTo(Map.of("documentName", "백엔드 이력서", "label", "v3에서 시작"));
    }

    @Test
    @DisplayName("바꾸면 그 칸의 공고 안 버전을 지우고, 번호 카운터는 1 로 돌아간다")
    void replace() throws Exception {
        Long applicationId = application("PREPARING");
        fixture.attach(applicationId, "RESUME", version("RESUME", "예전 이력서", 1));
        addPostingVersion(applicationId, "RESUME", 2);
        addPostingVersion(applicationId, "RESUME", 3);
        Long newVersionId = version("RESUME", "새 이력서", 2);

        attach(applicationId, "RESUME", newVersionId).andExpect(status().isOk());

        assertThat(listedDocument("RESUME")).isEqualTo(Map.of("documentName", "새 이력서", "label", "v2에서 시작"));
        assertThat(slots(applicationId))
                .containsExactly(Map.of("doc_type", "RESUME", "source_version_id", newVersionId, "last_version_no", 1));
        assertThat(postingVersionFiles(applicationId)).isEmpty();
    }

    @Test
    @DisplayName("바꿔도 다른 칸, 내 문서, 예전 제출 기록은 그대로다")
    void replaceKeepsOthers() throws Exception {
        Long applicationId = application("PREPARING");
        Long oldDocumentId = fixture.addDocument(userId, "RESUME", "예전 이력서");
        Long oldVersionId = fixture.addVersion(oldDocumentId, 1, null, null);
        Long portfolioVersionId = version("PORTFOLIO", "포트폴리오", 1);
        fixture.attach(applicationId, "RESUME", oldVersionId);
        fixture.attach(applicationId, "PORTFOLIO", portfolioVersionId);
        Long portfolioFileId = addPostingVersion(applicationId, "PORTFOLIO", 2);
        fixture.submit(applicationId, "RESUME", fixture.fileIdOf(oldVersionId));
        List<Object> oldVersions = myVersions(oldDocumentId);
        List<Map<String, Object>> submitted = submitted(applicationId);

        attach(applicationId, "RESUME", version("RESUME", "새 이력서", 1)).andExpect(status().isOk());

        assertThat(listedDocument("PORTFOLIO")).isEqualTo(Map.of("documentName", "포트폴리오", "label", "v1에서 시작, 공고 안 v2"));
        assertThat(postingVersionFiles(applicationId)).containsExactly(portfolioFileId);
        assertThat(myVersions(oldDocumentId)).isEqualTo(oldVersions);
        assertThat(submitted(applicationId)).isEqualTo(submitted);
    }

    @Test
    @DisplayName("빈 칸을 떼도 204 다")
    void detachEmpty() throws Exception {
        Long applicationId = application("PREPARING");

        detach(applicationId, "RESUME").andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("떼면 204 로 칸과 공고 안 버전을 지우고, 내 문서는 남는다")
    void detachDocument() throws Exception {
        Long applicationId = application("PREPARING");
        Long documentId = fixture.addDocument(userId, "RESUME", "백엔드 이력서");
        fixture.attach(applicationId, "RESUME", fixture.addVersion(documentId, 1, null, null));
        addPostingVersion(applicationId, "RESUME", 2);
        List<Object> versions = myVersions(documentId);

        detach(applicationId, "RESUME").andExpect(status().isNoContent());

        assertThat(listedDocument("RESUME")).isNull();
        assertThat(slots(applicationId)).isEmpty();
        assertThat(postingVersionRows()).isZero();
        assertThat(myVersions(documentId)).isEqualTo(versions);
    }

    @ParameterizedTest
    @ValueSource(strings = {"APPLIED", "DOC_PASSED", "INTERVIEW", "FINAL_PASSED", "REJECTED"})
    @DisplayName("준비 중이 아니면 붙이기, 바꾸기, 떼기가 모두 409 DOCUMENTS_LOCKED 이고 아무것도 바뀌지 않는다")
    void locked(String applicationStatus) throws Exception {
        Long applicationId = application(applicationStatus);
        fixture.attach(applicationId, "RESUME", version("RESUME", "이력서", 1));
        addPostingVersion(applicationId, "RESUME", 2);
        Long anotherResume = version("RESUME", "다른 이력서", 1);
        Long portfolio = version("PORTFOLIO", "포트폴리오", 1);
        List<Map<String, Object>> slots = slots(applicationId);
        List<Long> postingFiles = postingVersionFiles(applicationId);

        for (ResultActions result : List.of(
                attach(applicationId, "PORTFOLIO", portfolio),
                attach(applicationId, "RESUME", anotherResume),
                detach(applicationId, "RESUME"))) {
            result.andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error.code").value("DOCUMENTS_LOCKED"))
                    .andExpect(jsonPath("$.error.message").value("지원한 공고라 고칠 수 없어요."));
        }

        assertThat(slots(applicationId)).isEqualTo(slots);
        assertThat(postingVersionFiles(applicationId)).isEqualTo(postingFiles);
    }

    @Test
    @DisplayName("버전의 종류가 칸과 다르면 400 DOC_TYPE_MISMATCH 다")
    void docTypeMismatch() throws Exception {
        Long applicationId = application("PREPARING");

        attach(applicationId, "RESUME", version("PORTFOLIO", "포트폴리오", 1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("DOC_TYPE_MISMATCH"));

        assertThat(slots(applicationId)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"ETC", "UNKNOWN"})
    @DisplayName("ETC 칸과 없는 칸 이름은 붙이기와 떼기 모두 400 VALIDATION_FAILED 다")
    void invalidSlot(String docType) throws Exception {
        Long applicationId = application("PREPARING");
        Long versionId = version("ETC", "기타 문서", 1);

        for (ResultActions result :
                List.of(attach(applicationId, docType, versionId), detach(applicationId, docType))) {
            result.andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        }
    }

    @Test
    @DisplayName("본문에 documentVersionId 가 없으면 400 VALIDATION_FAILED 다")
    void missingVersionId() throws Exception {
        Long applicationId = application("PREPARING");

        perform(put("/api/v1/applications/{id}/documents/RESUME", applicationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("documentVersionId"))
                .andExpect(jsonPath("$.error.fieldErrors[0].reason").value("붙일 문서를 골라 주세요."));
    }

    @Test
    @DisplayName("지원이 없거나 남의 것이면 붙이기와 떼기 모두 404 이고, 남의 지원은 그대로다")
    void applicationNotMine() throws Exception {
        Long otherUser = fixture.createUser();
        Long othersLocked = fixture.addApplication(otherUser, "남의 회사", "남의 공고", "APPLIED");
        Long othersPreparing = fixture.addApplication(otherUser, "남의 회사2", "남의 공고2", "PREPARING");
        fixture.attach(
                othersPreparing,
                "RESUME",
                fixture.addVersion(fixture.addDocument(otherUser, "RESUME", "남의 이력서"), 1, null, null));
        List<Map<String, Object>> slots = slots(othersPreparing);
        Long versionId = version("RESUME", "이력서", 1);

        for (Long applicationId : List.of(othersLocked, othersPreparing, Long.MAX_VALUE)) {
            for (ResultActions result :
                    List.of(attach(applicationId, "RESUME", versionId), detach(applicationId, "RESUME"))) {
                result.andExpect(status().isNotFound())
                        .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
            }
        }

        assertThat(slots(othersPreparing)).isEqualTo(slots);
    }

    @Test
    @DisplayName("문서 버전이 없거나 남의 것이면 404 다")
    void versionNotMine() throws Exception {
        Long applicationId = application("PREPARING");
        Long otherUser = fixture.createUser();
        Long others = fixture.addVersion(fixture.addDocument(otherUser, "RESUME", "남의 이력서"), 1, null, null);

        for (Long versionId : List.of(others, Long.MAX_VALUE)) {
            attach(applicationId, "RESUME", versionId)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }

        assertThat(slots(applicationId)).isEmpty();
    }

    @Test
    @DisplayName("로그인하지 않으면 401 LOGIN_REQUIRED 다")
    void loginRequired() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                put("/api/v1/applications/1/documents/RESUME")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"documentVersionId\": 1}"),
                delete("/api/v1/applications/1/documents/RESUME"))) {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
        }
    }

    @Test
    @DisplayName("바꾸거나 떼서 아무도 안 쓰게 된 파일은 stored_files 에서 지우고 file_deletions 에 적는다")
    void releaseUnusedFiles() throws Exception {
        Long applicationId = application("PREPARING");
        fixture.attach(applicationId, "RESUME", version("RESUME", "이력서", 1));
        fixture.attach(applicationId, "PORTFOLIO", version("PORTFOLIO", "포트폴리오", 1));
        Long replaced = addPostingVersion(applicationId, "RESUME", 2);
        Long detached = addPostingVersion(applicationId, "PORTFOLIO", 2);
        String replacedKey = fixture.storageKeyOf(replaced);
        String detachedKey = fixture.storageKeyOf(detached);

        attach(applicationId, "RESUME", version("RESUME", "새 이력서", 1)).andExpect(status().isOk());
        detach(applicationId, "PORTFOLIO").andExpect(status().isNoContent());

        assertThat(fixture.fileExists(replaced)).isFalse();
        assertThat(fixture.fileExists(detached)).isFalse();
        assertThat(fixture.isDeletionRequested(replacedKey)).isTrue();
        assertThat(fixture.isDeletionRequested(detachedKey)).isTrue();
    }

    @Test
    @DisplayName("분석 기록만 가리키는 파일은 지우고, 분석 기록은 남긴다")
    void releaseAnalyzedFile() throws Exception {
        Long applicationId = application("PREPARING");
        fixture.attach(applicationId, "RESUME", version("RESUME", "이력서", 1));
        Long fileId = addPostingVersion(applicationId, "RESUME", 2);
        Long analysisId = analyze(applicationId, "RESUME", fileId);

        detach(applicationId, "RESUME").andExpect(status().isNoContent());

        assertThat(fixture.fileExists(fileId)).isFalse();
        assertThat(jdbc.queryForObject(
                        "select version_label from tailored_analysis_documents where analysis_id = ?",
                        String.class,
                        analysisId))
                .isEqualTo("공고 안 v2");
    }

    @ParameterizedTest
    @ValueSource(strings = {"document_versions", "submitted_documents", "application_document_versions"})
    @DisplayName("다른 곳에서 아직 쓰는 파일은 지우지 않는다")
    void keepUsedFiles(String usedBy) throws Exception {
        Long applicationId = application("PREPARING");
        Long documentId = fixture.addDocument(userId, "RESUME", "이력서");
        Long versionId = fixture.addVersion(documentId, 1, null, null);
        fixture.attach(applicationId, "RESUME", versionId);
        Long fileId = addPostingVersion(applicationId, "RESUME", 2);
        String storageKey = fixture.storageKeyOf(fileId);
        switch (usedBy) {
            case "document_versions" -> fixture.addVersionWithFile(documentId, 2, null, fileId);
            case "submitted_documents" -> fixture.submit(applicationId, "RESUME", fileId);
            default -> {
                Long another = application("PREPARING");
                fixture.attach(another, "RESUME", versionId);
                addPostingVersionOfFile(another, "RESUME", 2, fileId);
            }
        }

        detach(applicationId, "RESUME").andExpect(status().isNoContent());

        assertThat(fixture.fileExists(fileId)).isTrue();
        assertThat(fixture.isDeletionRequested(storageKey)).isFalse();
    }

    @Test
    @DisplayName("같은 빈 칸에 동시에 붙여도 둘 다 200 이고 행은 하나다")
    void attachTogether() throws Exception {
        Long applicationId = application("PREPARING");
        Long first = version("RESUME", "이력서 1", 1);
        Long second = version("RESUME", "이력서 2", 1);

        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            // 지원 행을 잡아 두면 INSERT 가 FK 확인에서 기다린다.
            List<Future<Integer>> results = transactionTemplate.execute(tx -> {
                jdbc.queryForList("select id from applications where id = ? for update", applicationId);
                List<Future<Integer>> started = List.of(first, second).stream()
                        .map(versionId -> executor.submit(() -> attach(applicationId, "RESUME", versionId)
                                .andReturn()
                                .getResponse()
                                .getStatus()))
                        .toList();
                sleep(Duration.ofSeconds(1));
                return started;
            });

            for (Future<Integer> result : results) {
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(200);
            }
        }

        assertThat(slots(applicationId)).hasSize(1);
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private List<Object> myVersions(Long documentId) throws Exception {
        String response =
                body(perform(get("/api/v1/documents/{id}", documentId)).andExpect(status().isOk()));
        return JsonPath.read(response, "$.data.versions[*]['id', 'versionNo', 'fileName']");
    }

    private List<Map<String, Object>> submitted(Long applicationId) {
        return jdbc.queryForList(
                "select s.doc_type, s.stored_file_id, s.version_label from submitted_documents s"
                        + " join application_status_histories h on h.id = s.status_history_id"
                        + " where h.application_id = ?",
                applicationId);
    }

    private Long version(String docType, String documentName, int versionNo) {
        return fixture.addVersion(fixture.addDocument(userId, docType, documentName), versionNo, null, null);
    }

    private List<Map<String, Object>> slots(Long applicationId) {
        return jdbc.queryForList(
                "select doc_type, source_version_id, last_version_no from application_documents"
                        + " where application_id = ? order by doc_type",
                applicationId);
    }

    private List<Long> postingVersionFiles(Long applicationId) {
        return jdbc.queryForList(
                "select v.stored_file_id from application_document_versions v"
                        + " join application_documents d on d.id = v.application_document_id"
                        + " where d.application_id = ? order by v.stored_file_id",
                Long.class,
                applicationId);
    }

    private Long application(String applicationStatus) {
        return fixture.addApplication(userId, "회사", "공고", applicationStatus);
    }

    private ResultActions attach(Long applicationId, String docType, Long versionId) throws Exception {
        return perform(put("/api/v1/applications/{id}/documents/{docType}", applicationId, docType)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"documentVersionId\": %d}".formatted(versionId)));
    }

    private ResultActions detach(Long applicationId, String docType) throws Exception {
        return perform(delete("/api/v1/applications/{id}/documents/{docType}", applicationId, docType));
    }

    private int postingVersionRows() {
        return jdbc.queryForObject(
                "select count(*) from application_document_versions v"
                        + " join stored_files f on f.id = v.stored_file_id where f.user_id = ?",
                Integer.class,
                userId);
    }

    private Long addPostingVersion(Long applicationId, String docType, int versionNo) {
        Long fileId = fixture.addFile(userId);
        addPostingVersionOfFile(applicationId, docType, versionNo, fileId);
        return fileId;
    }

    private void addPostingVersionOfFile(Long applicationId, String docType, int versionNo, Long fileId) {
        Long slotId = jdbc.queryForObject(
                "select id from application_documents where application_id = ? and doc_type = ?",
                Long.class,
                applicationId,
                docType);
        fixture.addApplicationVersion(slotId, versionNo, fileId);
        jdbc.update("update application_documents set last_version_no = ? where id = ?", versionNo, slotId);
    }

    private Long analyze(Long applicationId, String docType, Long fileId) {
        jdbc.update(
                "insert into tailored_analyses (user_id, posting_id, application_id, bundle_key, status)"
                        + " select user_id, posting_id, id, repeat('0', 64), 'DONE' from applications where id = ?",
                applicationId);
        Long analysisId = jdbc.queryForObject(
                "select id from tailored_analyses where application_id = ?", Long.class, applicationId);
        jdbc.update(
                "insert into tailored_analysis_documents (analysis_id, doc_type, stored_file_id, version_label)"
                        + " values (?, ?, ?, '공고 안 v2')",
                analysisId,
                docType,
                fileId);
        return analysisId;
    }

    private Object listedDocument(String docType) throws Exception {
        String response = body(perform(get("/api/v1/applications")).andExpect(status().isOk()));
        return JsonPath.read(response, "$.data.items[0].documents." + docType);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
