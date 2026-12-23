package com.back.domain.document.controller;

import static com.back.domain.document.support.DocumentFixture.MB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 문서 용량, 상세 조회. */
@IntegrationTest
@AutoConfigureMockMvc
class DocumentQueryTest {

    /** f.* 처럼 모든 칸을 읽는 것. SQL 글자에 extracted_text 가 안 보여도 본문까지 읽는다. */
    private static final Pattern ALL_COLUMNS = Pattern.compile("(\\.|select\\s+)\\*");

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

    // ---------- 공통 ----------

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/documents/storage", "/api/v1/documents/1"})
    @DisplayName("토큰이 없으면 401")
    void loginRequired(String path) throws Exception {
        mockMvc.perform(get(path))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
    }

    // ---------- 용량 ----------

    @Test
    @DisplayName("용량은 내 파일 크기의 합이고, 파일이 없으면 0 이다. 남의 파일은 세지 않는다")
    void storage() throws Exception {
        fixture.useStorage(fixture.createUser(), 5 * MB);
        call("/storage").andExpect(status().isOk()).andExpect(content().json("""
                        {"success": true, "data": {"usedBytes": 0, "limitBytes": 209715200}}
                        """));

        fixture.useStorage(userId, 40 * MB); // 30MB + 10MB 두 파일
        call("/storage").andExpect(jsonPath("$.data.usedBytes").value(40 * MB));
    }

    // ---------- 상세 ----------

    @Test
    @DisplayName("상세는 명세 3-4 의 모든 칸을 준다. 버전은 최신 순이고 빈 번호는 당기지 않는다")
    void detail() throws Exception {
        Long documentId = fixture.addDocument(userId, "RESUME", "백엔드 이력서");
        Long v1 = fixture.addVersion(documentId, 1, null, null);
        Long v3 = fixture.addVersion(documentId, 3, "프로젝트 보강", "본문");
        Long v4 = fixture.addVersion(documentId, 4, "아직 안 씀", "본문");
        jdbc.update(
                "update document_versions set created_at = '2026-12-20 21:00:00' where document_id = ?", documentId);
        fixture.setBase(userId, "RESUME", v3);
        Long other = fixture.createUser();
        fixture.setBase(
                other, "RESUME", fixture.addVersion(fixture.addDocument(other, "RESUME", "남의 문서"), 1, null, null));
        Long first = fixture.addApplication(userId, "토스", "Server Developer", "APPLIED");
        Long second = fixture.addApplication(userId, "카카오", "백엔드 개발자", "PREPARING");
        fixture.attach(first, "RESUME", v1);
        fixture.attach(second, "RESUME", v1);

        call("/" + documentId)
                .andExpect(status().isOk())
                .andExpect(content()
                        .json(
                                """
                        {"success": true, "data": {
                          "id": %d, "docType": "RESUME", "name": "백엔드 이력서",
                          "versions": [
                            {"id": %d, "versionNo": 4, "fileName": "v4.pdf", "sizeBytes": 100,
                             "uploadedAt": "2026-12-20T21:00:00+09:00", "memo": "아직 안 씀", "isBase": false,
                             "extractFailed": false, "attachedCount": 0, "deletable": true, "review": null},
                            {"id": %d, "versionNo": 3, "fileName": "v3.pdf", "sizeBytes": 100,
                             "uploadedAt": "2026-12-20T21:00:00+09:00", "memo": "프로젝트 보강", "isBase": true,
                             "extractFailed": false, "attachedCount": 0, "deletable": false, "review": null},
                            {"id": %d, "versionNo": 1, "fileName": "v1.pdf", "sizeBytes": 100,
                             "uploadedAt": "2026-12-20T21:00:00+09:00", "memo": null, "isBase": false,
                             "extractFailed": true, "attachedCount": 2, "deletable": false, "review": null}
                          ],
                          "attachedApplications": [
                            {"applicationId": %d, "postingId": %d, "companyName": "카카오",
                             "postingTitle": "백엔드 개발자", "versionNo": 1, "status": "PREPARING"},
                            {"applicationId": %d, "postingId": %d, "companyName": "토스",
                             "postingTitle": "Server Developer", "versionNo": 1, "status": "APPLIED"}
                          ]
                        }}
                        """.formatted(
                                        documentId, v4, v3, v1, second, postingId(second), first, postingId(first)),
                                JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("없는 문서와 남의 문서는 똑같이 404, 숫자가 아닌 id 는 400")
    void detailNotFound() throws Exception {
        Long othersDocument = fixture.addDocument(fixture.createUser(), "RESUME", "남의 문서");
        fixture.addVersion(othersDocument, 1, null, "본문");

        for (Object id : List.of(othersDocument, Long.MAX_VALUE)) {
            call("/" + id)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
        call("/abc")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("남의 지원이 내 버전을 가리키고 있어도 그 지원 정보는 상세에 나오지 않는다")
    void othersApplicationIsHidden() throws Exception {
        Long documentId = addDocument("RESUME", "이력서");
        Long others = fixture.addApplication(fixture.createUser(), "남의 회사", "남의 공고", "APPLIED");
        fixture.attach(others, "RESUME", latestVersionId(documentId));

        call("/" + documentId)
                .andExpect(jsonPath("$.data.attachedApplications").isEmpty())
                .andExpect(jsonPath("$.data.versions[0].attachedCount").value(0));
    }

    // ---------- 실행된 SQL ----------

    @Test
    @DisplayName("용량, 상세는 본문(extracted_text)을 읽지 않는다")
    void neverReadsExtractedText() throws Exception {
        Long documentId = addDocument("RESUME", "이력서");

        for (String path : List.of("/storage", "/" + documentId)) {
            assertThat(sqlOf(path))
                    .isNotEmpty()
                    .noneMatch(sql -> sql.contains("extracted_text")
                            || ALL_COLUMNS.matcher(sql).find());
        }
    }

    @Test
    @DisplayName("버전이 늘어도 상세의 쿼리 수는 4개로 같다")
    void queryCount() throws Exception {
        Long documentId = addDocument("RESUME", "이력서");
        assertThat(sqlOf("/" + documentId)).hasSize(4);

        for (int versionNo = 2; versionNo <= 5; versionNo++) {
            fixture.addVersion(documentId, versionNo, null, "본문");
        }
        assertThat(sqlOf("/" + documentId)).hasSize(4);
    }

    // ---------- 도우미 ----------

    /** 버전 하나짜리 내 문서. 본문은 "본문" 이다. */
    private Long addDocument(String docType, String name) {
        Long documentId = fixture.addDocument(userId, docType, name);
        fixture.addVersion(documentId, 1, null, "본문");
        return documentId;
    }

    private Long latestVersionId(Long documentId) {
        return jdbc.queryForObject(
                "select max(id) from document_versions where document_id = ?", Long.class, documentId);
    }

    private Long postingId(Long applicationId) {
        return jdbc.queryForObject("select posting_id from applications where id = ?", Long.class, applicationId);
    }

    /** /api/v1/documents 뒤에 path 를 붙여 부른다. */
    private ResultActions call(String path) throws Exception {
        return perform(get("/api/v1/documents" + path));
    }

    /** 토큰 검사를 건너뛰고 로그인한 것으로 한다. */
    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }

    /** 요청을 처리하는 동안 하이버네이트가 실행한 SQL. */
    private List<String> sqlOf(String path) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger("org.hibernate.SQL");
        Level before = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
        try {
            call(path).andExpect(status().isOk());
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }
}
