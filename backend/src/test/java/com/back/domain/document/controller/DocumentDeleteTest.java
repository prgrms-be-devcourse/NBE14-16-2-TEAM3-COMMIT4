package com.back.domain.document.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.back.domain.document.service.DocumentDeleteService;
import com.back.domain.document.service.DocumentService;
import com.back.domain.document.support.DocumentFixture;
import com.back.domain.document.support.TestFiles;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.support.TransactionTemplate;

/** 버전 삭제와 문서 삭제. */
@IntegrationTest
@AutoConfigureMockMvc
class DocumentDeleteTest {

    private static final List<String> TABLES = List.of(
            "users",
            "stored_files",
            "documents",
            "document_versions",
            "base_documents",
            "normalized_documents",
            "applications",
            "application_documents",
            "application_document_versions",
            "submitted_documents",
            "file_deletions");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private DocumentService documentService;

    @Autowired
    private DocumentDeleteService deleteService;

    @Autowired
    private TransactionTemplate transactionTemplate;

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

    // ---------- 버전 삭제 ----------

    @Test
    @DisplayName("가운데 버전을 지우면 204 이고, 남은 번호는 그대로다. 파일 행은 지울 목록으로 옮겨진다")
    void deleteVersion() throws Exception {
        Long documentId = addDocument("RESUME", 3);
        Long fileId = fixture.fileIdOf(versionId(documentId, 2));
        String storageKey = fixture.storageKeyOf(fileId);

        deleteVersion(documentId, versionId(documentId, 2))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(versionNos(documentId)).containsExactly(1, 3);
        assertThat(fixture.fileExists(fileId)).isFalse();
        assertThat(fixture.isDeletionRequested(storageKey)).isTrue();
        assertThat(fixture.count("stored_files")).isEqualTo(2);
    }

    @Test
    @DisplayName("마지막 번호를 지워도 새 버전은 그 번호를 다시 쓰지 않는다")
    void versionNoIsNotReused() throws Exception {
        Long documentId = addDocument("RESUME", 3);
        deleteVersion(documentId, versionId(documentId, 3)).andExpect(status().isNoContent());

        mockMvc.perform(multipart("/api/v1/documents/" + documentId + "/versions")
                        .file(new MockMultipartFile("file", "a.pdf", "application/pdf", TestFiles.pdf()))
                        .with(login()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.versionNo").value(4));
        assertThat(versionNos(documentId)).containsExactly(1, 2, 4);
    }

    @Test
    @DisplayName("마지막 남은 버전을 지우면 문서와 파일 행도 사라진다")
    void deleteLastVersion() throws Exception {
        Long documentId = addDocument("RESUME", 1);

        deleteVersion(documentId, versionId(documentId, 1)).andExpect(status().isNoContent());

        assertThat(fixture.count("documents")).isZero();
        assertThat(fixture.count("stored_files")).isZero();
        call(get("/api/v1/documents/" + documentId)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("지원에 붙인 버전은 베이스여도 409 VERSION_ATTACHED 와 지원 id 를 준다. 다른 버전은 지울 수 있다")
    void versionAttached() throws Exception {
        Long documentId = addDocument("RESUME", 3);
        Long v1 = versionId(documentId, 1);
        fixture.setBase(userId, "RESUME", v1);
        Long first = attachToNewApplication(userId, v1);
        Long second = attachToNewApplication(userId, v1);
        attachToNewApplication(userId, versionId(documentId, 2)); // 다른 버전의 지원은 알려 주지 않는다
        Map<String, Object> before = snapshot();

        deleteVersion(documentId, v1)
                .andExpect(status().isConflict())
                .andExpect(content().json("""
                        {"error": {
                          "code": "VERSION_ATTACHED",
                          "message": "지원에 붙인 버전은 지울 수 없어요. 지원에서 다른 버전으로 바꾸거나 지원을 삭제하면 지울 수 있어요.",
                          "details": {"applicationIds": [%d, %d]}
                        }}
                        """.formatted(first, second)));

        assertThat(snapshot()).isEqualTo(before);
        deleteVersion(documentId, versionId(documentId, 3)).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("베이스 버전은 하나 남은 버전이어도 409 VERSION_IS_BASE")
    void versionIsBase() throws Exception {
        Long documentId = addDocument("RESUME", 1);
        fixture.setBase(userId, "RESUME", versionId(documentId, 1));
        Map<String, Object> before = snapshot();

        deleteVersion(documentId, versionId(documentId, 1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("VERSION_IS_BASE"))
                .andExpect(jsonPath("$.error.message").value("베이스 버전은 지울 수 없어요. 다른 버전을 베이스로 정하면 지울 수 있어요."));

        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("없는 버전, 내 다른 문서의 버전, 남의 문서와 버전은 모두 404 이고 아무것도 지우지 않는다")
    void versionNotFound() throws Exception {
        Long documentId = addDocument("RESUME", 2);
        Long otherDocument = addDocument("RESUME", 2);
        Long others = addDocument(fixture.createUser(), "RESUME", 2);
        Map<String, Object> before = snapshot();

        for (List<Long> ids : List.of(
                List.of(documentId, Long.MAX_VALUE),
                List.of(documentId, versionId(otherDocument, 1)),
                List.of(documentId, versionId(others, 1)),
                List.of(others, versionId(others, 1)),
                List.of(others, versionId(documentId, 1)),
                List.of(Long.MAX_VALUE, versionId(documentId, 1)))) {
            deleteVersion(ids.get(0), ids.get(1))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }

        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("남의 지원만 가리키는 버전도 500 이 아니라 409 이고, 남의 지원 id 는 알려 주지 않는다")
    void attachedByOthers() throws Exception {
        Long documentId = addDocument("RESUME", 1);
        attachToNewApplication(fixture.createUser(), versionId(documentId, 1));

        deleteVersion(documentId, versionId(documentId, 1))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("VERSION_ATTACHED"))
                .andExpect(jsonPath("$.error.details.applicationIds").isEmpty());
        deleteDocument(documentId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_ATTACHED"))
                .andExpect(jsonPath("$.error.details.applicationIds").isEmpty());
    }

    @Test
    @DisplayName("버전을 지우면 검토 결과는 사라지고, AI 호출 기록과 분석 기록은 가리키던 id 만 비우고 남는다")
    void relatedRecords() throws Exception {
        Long documentId = addDocument("RESUME", 2);
        Long versionId = versionId(documentId, 1);
        Long applicationId = fixture.addApplication(userId, "회사", "공고", "PREPARING");
        jdbc.update("insert into normalized_documents (document_version_id, method) values (?, 'MANUAL')", versionId);
        jdbc.update(
                "insert into ai_call_logs (user_id, call_type, document_version_id, result, counted, started_at, finished_at)"
                        + " values (?, 'BASE_REVIEW', ?, 'SUCCESS', true, now(6), now(6))",
                userId,
                versionId);
        jdbc.update(
                "insert into tailored_analyses (user_id, posting_id, bundle_key, status)"
                        + " select user_id, posting_id, 'key', 'DONE' from applications where id = ?",
                applicationId);
        jdbc.update(
                "insert into tailored_analysis_documents (analysis_id, doc_type, stored_file_id, version_label)"
                        + " select id, 'RESUME', ?, '이력서 v1' from tailored_analyses where user_id = ?",
                fixture.fileIdOf(versionId),
                userId);

        deleteVersion(documentId, versionId).andExpect(status().isNoContent());

        assertThat(jdbc.queryForObject(
                        "select count(*) from normalized_documents where document_version_id = ?",
                        Integer.class,
                        versionId))
                .isZero();
        assertThat(jdbc.queryForMap("select document_version_id, counted from ai_call_logs where user_id = ?", userId))
                .containsEntry("document_version_id", null)
                .containsEntry("counted", true);
        assertThat(jdbc.queryForMap(
                        "select d.stored_file_id, d.version_label from tailored_analysis_documents d"
                                + " join tailored_analyses a on a.id = d.analysis_id where a.user_id = ?",
                        userId))
                .containsEntry("stored_file_id", null)
                .containsEntry("version_label", "이력서 v1");
        jdbc.update("delete from ai_call_logs where user_id = ?", userId);
    }

    // ---------- 문서 삭제 ----------

    @Test
    @DisplayName("베이스 문서를 지우면 비워진 종류를 주고, 모든 버전과 파일 행이 사라져 용량이 바로 줄어든다")
    void deleteBaseDocument() throws Exception {
        Long documentId = addDocument("RESUME", 3);
        fixture.setBase(userId, "RESUME", versionId(documentId, 2));
        Long keptDocument = addDocument("PORTFOLIO", 1);
        fixture.setBase(userId, "PORTFOLIO", versionId(keptDocument, 1));

        deleteDocument(documentId)
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"success": true, "data": {"clearedBaseType": "RESUME"}}
                        """, JsonCompareMode.STRICT));

        call(get("/api/v1/documents/storage"))
                .andExpect(jsonPath("$.data.usedBytes").value(100));
        assertThat(jdbc.queryForList("select id from documents where user_id = ?", Long.class, userId))
                .containsExactly(keptDocument);
        assertThat(jdbc.queryForList("select doc_type from base_documents where user_id = ?", String.class, userId))
                .containsExactly("PORTFOLIO");
    }

    @Test
    @DisplayName("같은 종류의 다른 문서가 베이스면 null 을 주고 그 베이스는 그대로다. 베이스가 없는 기타 문서도 null 이다")
    void deleteNonBaseDocument() throws Exception {
        Long base = addDocument("RESUME", 1);
        fixture.setBase(userId, "RESUME", versionId(base, 1));

        for (Long documentId : List.of(addDocument("RESUME", 1), addDocument("ETC", 1))) {
            deleteDocument(documentId)
                    .andExpect(status().isOk())
                    .andExpect(content().json("""
                            {"success": true, "data": {"clearedBaseType": null}}
                            """, JsonCompareMode.STRICT));
        }

        assertThat(fixture.count("base_documents")).isEqualTo(1);
        assertThat(fixture.count("documents")).isEqualTo(1);
    }

    @Test
    @DisplayName("버전 하나만 지원에 붙어 있어도 409 이고 버전, 파일, 베이스가 모두 그대로다")
    void documentAttached() throws Exception {
        Long documentId = addDocument("RESUME", 3);
        fixture.setBase(userId, "RESUME", versionId(documentId, 3));
        Long applicationId = attachToNewApplication(userId, versionId(documentId, 2));
        Map<String, Object> before = snapshot();

        deleteDocument(documentId)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("DOCUMENT_ATTACHED"))
                .andExpect(jsonPath("$.error.message")
                        .value("지원에 붙인 버전이 있어서 문서를 지울 수 없어요. 지원에서 다른 문서로 바꾸거나 지원을 삭제하면 지울 수 있어요."))
                .andExpect(jsonPath("$.error.details.applicationIds", contains(applicationId.intValue())));

        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("없는 문서와 남의 문서는 404 이고 아무것도 지우지 않는다")
    void documentNotFound() throws Exception {
        Long others = addDocument(fixture.createUser(), "RESUME", 2);
        Map<String, Object> before = snapshot();

        for (Long id : List.of(others, Long.MAX_VALUE)) {
            deleteDocument(id)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }

        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("내 문서를 지워도 남의 문서, 버전, 파일, 베이스는 그대로다")
    void othersAreKept() throws Exception {
        Long other = fixture.createUser();
        Long others = addDocument(other, "RESUME", 2);
        fixture.setBase(other, "RESUME", versionId(others, 1));
        Long documentId = addDocument("RESUME", 2);

        deleteDocument(documentId).andExpect(status().isOk());

        assertThat(versionNos(others)).containsExactly(1, 2);
        assertThat(jdbc.queryForObject("select count(*) from stored_files where user_id = ?", Integer.class, other))
                .isEqualTo(2);
        assertThat(fixture.count("base_documents")).isEqualTo(1);
    }

    // ---------- 공통 ----------

    @Test
    @DisplayName("토큰이 없거나 탈퇴한 사용자면 401")
    void loginRequired() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                delete("/api/v1/documents/1"),
                delete("/api/v1/documents/1/versions/1"),
                patch("/api/v1/documents/1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"가\"}"))) {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
        }

        for (Runnable task : List.<Runnable>of(
                () -> documentService.rename(Long.MAX_VALUE, 1L, "가"),
                () -> deleteService.deleteDocument(Long.MAX_VALUE, 1L),
                () -> deleteService.deleteVersion(Long.MAX_VALUE, 1L, 1L))) {
            assertThatThrownBy(task::run)
                    .isInstanceOfSatisfying(
                            BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LOGIN_REQUIRED));
        }
    }

    @Test
    @DisplayName("커밋 전에 롤백되면 모든 행과 실제 파일이 그대로다")
    void rollback() throws Exception {
        Long documentId = addDocument("RESUME", 2);
        fixture.setBase(userId, "RESUME", versionId(documentId, 1));
        Path file = fixture.writeFile(fixture.fileIdOf(versionId(documentId, 1)));
        Long singleVersion = addDocument("ETC", 1);
        Map<String, Object> before = snapshot();

        transactionTemplate.executeWithoutResult(tx -> {
            deleteService.deleteDocument(userId, documentId);
            deleteService.deleteVersion(userId, singleVersion, versionId(singleVersion, 1));
            assertThat(fixture.count("documents")).isZero(); // 롤백 전에는 정말 지워져 있다
            tx.setRollbackOnly();
        });

        assertThat(snapshot()).isEqualTo(before);
        assertThat(file).exists();
    }

    @Test
    @DisplayName("파일을 정리하다 실패하면 먼저 지운 문서, 버전, 베이스도 되돌아온다")
    void failureInCleaning() throws Exception {
        Long documentId = addDocument("RESUME", 2);
        fixture.setBase(userId, "RESUME", versionId(documentId, 1));
        // 지울 목록에 같은 storage_key 가 이미 있어 마지막 단계에서 실패한다
        jdbc.update(
                "insert into file_deletions (storage_key) values (?)",
                fixture.storageKeyOf(fixture.fileIdOf(versionId(documentId, 2))));
        Map<String, Object> before = snapshot();

        assertThatThrownBy(() -> deleteService.deleteDocument(userId, documentId))
                .isInstanceOf(DataIntegrityViolationException.class);

        assertThat(snapshot()).isEqualTo(before);
    }

    @Test
    @DisplayName("삭제할 때 본문(extracted_text)을 읽지 않는다")
    void neverReadsExtractedText() throws Exception {
        Long documentId = addDocument("RESUME", 3);
        Long lastOne = addDocument("RESUME", 1);

        List<String> sql = sqlOf(() -> {
            deleteService.deleteVersion(userId, documentId, versionId(documentId, 2));
            deleteService.deleteVersion(userId, lastOne, versionId(lastOne, 1));
            deleteService.deleteDocument(userId, documentId);
        });

        assertThat(sql)
                .anyMatch(statement -> statement.contains("stored_files"))
                .noneMatch(statement -> statement.contains("extracted_text") || statement.contains(".*"));
        assertThat(fixture.count("stored_files")).isZero();
    }

    // ---------- 도우미 ----------

    private Long addDocument(String docType, int versionCount) {
        return addDocument(userId, docType, versionCount);
    }

    /** v1 부터 versionCount 개의 버전을 가진 문서. */
    private Long addDocument(Long owner, String docType, int versionCount) {
        Long documentId = fixture.addDocument(owner, docType, "문서");
        for (int versionNo = 1; versionNo <= versionCount; versionNo++) {
            fixture.addVersion(documentId, versionNo, null, "본문");
        }
        jdbc.update("update documents set last_version_no = ? where id = ?", versionCount, documentId);
        return documentId;
    }

    private Long attachToNewApplication(Long owner, Long versionId) {
        Long applicationId = fixture.addApplication(owner, "회사", "공고", "PREPARING");
        fixture.attach(applicationId, "RESUME", versionId);
        return applicationId;
    }

    private Long versionId(Long documentId, int versionNo) {
        return jdbc.queryForObject(
                "select id from document_versions where document_id = ? and version_no = ?",
                Long.class,
                documentId,
                versionNo);
    }

    private List<Integer> versionNos(Long documentId) {
        return jdbc.queryForList(
                "select version_no from document_versions where document_id = ? order by version_no",
                Integer.class,
                documentId);
    }

    /** 삭제와 관계있는 모든 테이블의 모든 행. */
    private Map<String, Object> snapshot() {
        Map<String, Object> rows = new LinkedHashMap<>();
        for (String table : TABLES) {
            rows.put(table, jdbc.queryForList("select * from " + table + " order by 1, 2"));
        }
        return rows;
    }

    private static List<String> sqlOf(Runnable task) {
        Logger logger = (Logger) LoggerFactory.getLogger("org.hibernate.SQL");
        Level before = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
        try {
            task.run();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    private ResultActions deleteDocument(Long documentId) throws Exception {
        return call(delete("/api/v1/documents/" + documentId));
    }

    private ResultActions deleteVersion(Long documentId, Long versionId) throws Exception {
        return call(delete("/api/v1/documents/" + documentId + "/versions/" + versionId));
    }

    private ResultActions call(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(login()));
    }

    private RequestPostProcessor login() {
        return authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()));
    }
}
