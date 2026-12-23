package com.back.domain.document.controller;

import static com.back.domain.document.support.DocumentFixture.MB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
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
import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import org.springframework.test.web.servlet.ResultMatcher;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 문서 용량, 상세, 목록, 검색 조회. */
@IntegrationTest
@AutoConfigureMockMvc
class DocumentQueryTest {

    /** 본문이 검색 조건(like)이 아닌 곳에 쓰인 것. */
    private static final Pattern TEXT_NOT_IN_LIKE = Pattern.compile("extracted_text(?!\\s+like)");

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
    @ValueSource(strings = {"/api/v1/documents", "/api/v1/documents/storage", "/api/v1/documents/1"})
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
    @DisplayName("남의 지원이 내 버전을 가리키고 있어도 그 지원 정보는 상세와 목록에 나오지 않는다")
    void othersApplicationIsHidden() throws Exception {
        Long documentId = addDocument("RESUME", "이력서");
        Long others = fixture.addApplication(fixture.createUser(), "남의 회사", "남의 공고", "APPLIED");
        fixture.attach(others, "RESUME", latestVersionId(documentId));

        call("/" + documentId)
                .andExpect(jsonPath("$.data.attachedApplications").isEmpty())
                .andExpect(jsonPath("$.data.versions[0].attachedCount").value(0));
        call("").andExpect(jsonPath("$.data.items[0].attachedApplicationCount").value(0));
    }

    // ---------- 목록 ----------

    @Test
    @DisplayName("문서가 없으면 빈 목록과 0 을 준다. 남의 문서는 보이지 않는다")
    void emptyList() throws Exception {
        Long other = fixture.createUser();
        fixture.addVersion(fixture.addDocument(other, "RESUME", "남의 문서"), 1, null, "본문");

        call("").andExpect(status().isOk()).andExpect(content().json("""
                        {"success": true, "data": {
                          "items": [],
                          "countsByType": {"ALL": 0, "RESUME": 0, "PORTFOLIO": 0, "COVER_LETTER": 0, "ETC": 0},
                          "nextCursor": null, "hasNext": false, "totalCount": 0
                        }}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("목록은 명세 3-1 의 모든 칸을 준다. 최신 버전이 지워졌으면 남은 버전을 보여 준다")
    void list() throws Exception {
        Long documentId = fixture.addDocument(userId, "RESUME", "백엔드 이력서");
        Long v1 = fixture.addVersion(documentId, 1, null, "본문");
        Long v2 = fixture.addVersion(documentId, 2, null, null);
        // v3 까지 올렸다가 v3 을 지운 상태
        jdbc.update("update documents set last_version_no = 3 where id = ?", documentId);
        jdbc.update("update document_versions set created_at = '2026-12-20 21:00:00' where id = ?", v2);
        fixture.setBase(userId, "RESUME", v1);
        fixture.attach(fixture.addApplication(userId, "토스", "서버", "APPLIED"), "RESUME", v1);
        fixture.attach(fixture.addApplication(userId, "카카오", "서버", "APPLIED"), "RESUME", v2);

        call("").andExpect(status().isOk())
                .andExpect(content().json("""
                        {"success": true, "data": {
                          "items": [
                            {"id": %d, "docType": "RESUME", "name": "백엔드 이력서", "isBase": true,
                             "latestVersion": {"id": %d, "versionNo": 2, "fileName": "v2.pdf", "sizeBytes": 100,
                               "uploadedAt": "2026-12-20T21:00:00+09:00", "extractFailed": true},
                             "versionCount": 2, "attachedApplicationCount": 2}
                          ],
                          "countsByType": {"ALL": 1, "RESUME": 1, "PORTFOLIO": 0, "COVER_LETTER": 0, "ETC": 0},
                          "nextCursor": null, "hasNext": false, "totalCount": 1
                        }}
                        """.formatted(documentId, v2), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("종류를 고르면 totalCount 만 바뀌고 countsByType 은 그대로다. 빈 값은 전체다")
    void filterByType() throws Exception {
        addDocument("RESUME", "이력서1");
        addDocument("RESUME", "이력서2");
        addDocument("ETC", "기타");

        call("?docType=RESUME")
                .andExpect(names("이력서2", "이력서1"))
                .andExpect(jsonPath("$.data.totalCount").value(2))
                .andExpect(jsonPath("$.data.countsByType.ALL").value(3))
                .andExpect(jsonPath("$.data.countsByType.ETC").value(1));
        call("?docType=&cursor=&query=")
                .andExpect(names("기타", "이력서2", "이력서1"))
                .andExpect(jsonPath("$.data.totalCount").value(3));
    }

    @Test
    @DisplayName("쪽을 끝까지 넘기면 모든 문서가 최근에 버전을 올린 순으로 한 번씩 나온다")
    void paging() throws Exception {
        Long old = addDocument("RESUME", "가");
        addDocument("RESUME", "나");
        addDocument("ETC", "다");
        addDocument("ETC", "라");
        fixture.addVersion(old, 2, null, "새 본문"); // 가장 옛 문서가 맨 앞으로 온다

        assertThat(allNames("size=1")).containsExactly("가", "라", "다", "나");
        assertThat(allNames("size=3")).containsExactly("가", "라", "다", "나");
        // 문서 수가 size 와 딱 같으면 다음 쪽이 없다
        call("?size=4")
                .andExpect(names("가", "라", "다", "나"))
                .andExpect(jsonPath("$.data.hasNext").value(false))
                .andExpect(jsonPath("$.data.nextCursor").value((Object) null));
    }

    @Test
    @DisplayName("size 는 비우면 20 이고 50 까지 된다")
    void size() throws Exception {
        for (int i = 0; i < 51; i++) {
            addDocument("ETC", "문서" + i);
        }

        call("").andExpect(jsonPath("$.data.items", hasSize(20)));
        call("?size=50")
                .andExpect(jsonPath("$.data.items", hasSize(50)))
                .andExpect(jsonPath("$.data.hasNext").value(true))
                .andExpect(jsonPath("$.data.totalCount").value(51));
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=0", "size=51", "size=a", "docType=WRONG", "cursor=abc"})
    @DisplayName("잘못된 값은 400 이고, 자바 클래스 이름이 새지 않는다")
    void badParameter(String parameter) throws Exception {
        String body = call("?" + parameter)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(body).doesNotContain("java", "com.back");
    }

    // ---------- 검색 ----------

    @ParameterizedTest(name = "[{0}] -> {1}")
    @CsvSource(
            delimiter = '|',
            value = {
                "이름말|이름 문서",
                "메모말|메모 문서",
                "본문말|본문 문서",
                "'  본문말  '|본문 문서",
                "SPRING|본문 문서",
                "100%|기호 문서",
                "a_b|기호 문서",
                "!|기호 문서",
                "\\|기호 문서",
            })
    @DisplayName("이름, 메모, 본문에서 찾는다. 옛 버전도 보고, 대소문자는 구분하지 않고, 기호는 글자 그대로 찾는다")
    void searchEverywhere(String query, String expected) throws Exception {
        fixture.addVersion(fixture.addDocument(userId, "RESUME", "이름 문서 (이름말)"), 1, null, null);
        Long memo = fixture.addDocument(userId, "RESUME", "메모 문서");
        fixture.addVersion(memo, 1, "옛 메모말", "가나다");
        fixture.addVersion(memo, 2, null, "가나다 1000 aXb");
        Long text = fixture.addDocument(userId, "RESUME", "본문 문서");
        fixture.addVersion(text, 1, null, "첫 줄\n여기 본문말 있음 Spring Boot");
        fixture.addVersion(text, 2, null, "또 본문말");
        fixture.addVersion(text, 3, null, null);
        fixture.addVersion(fixture.addDocument(userId, "RESUME", "기호 문서"), 1, null, "성능 100% 개선 a_b ! \\");
        Long other = fixture.createUser();
        fixture.addVersion(fixture.addDocument(other, "RESUME", "이름말 남의"), 1, "메모말", "본문말 spring 100% a_b ! \\");

        String body = search(query, "")
                .andExpect(jsonPath("$.data.items", hasSize(1)))
                .andExpect(jsonPath("$.data.totalCount").value(1))
                .andExpect(jsonPath("$.data.countsByType.ALL").value(4))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(JsonPath.<String>read(body, "$.data.items[0].name")).startsWith(expected);
    }

    @Test
    @DisplayName("공백만 넣으면 검색하지 않고, 찾는 말이 없으면 빈 목록이다")
    void searchBlankAndNothing() throws Exception {
        addDocument("RESUME", "이력서");

        search("   ", "").andExpect(names("이력서"));
        search("없는말", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.totalCount").value(0))
                .andExpect(jsonPath("$.data.countsByType.ALL").value(1));
    }

    @Test
    @DisplayName("검색어는 100자까지 되고 101자는 400")
    void queryLength() throws Exception {
        search("가".repeat(100), "").andExpect(status().isOk());
        search("가".repeat(101), "")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("검색은 종류 필터, 쪽 넘기기와 함께 된다")
    void searchWithFilterAndPaging() throws Exception {
        addDocument("RESUME", "찾기1");
        addDocument("ETC", "찾기2");
        addDocument("RESUME", "다른 것");
        addDocument("RESUME", "찾기3");

        assertThat(allNames("query=찾기&size=1")).containsExactly("찾기3", "찾기2", "찾기1");
        search("찾기", "RESUME")
                .andExpect(names("찾기3", "찾기1"))
                .andExpect(jsonPath("$.data.totalCount").value(2));
    }

    // ---------- 실행된 SQL ----------

    @Test
    @DisplayName("용량, 상세, 목록은 본문(extracted_text)을 읽지 않고, 검색은 like 조건으로만 쓴다")
    void neverReadsExtractedText() throws Exception {
        Long documentId = addDocument("RESUME", "이력서");

        for (String path : List.of("/storage", "/" + documentId, "", "?docType=RESUME")) {
            assertThat(sqlOf(path))
                    .isNotEmpty()
                    .noneMatch(sql -> sql.contains("extracted_text")
                            || ALL_COLUMNS.matcher(sql).find());
        }
        assertThat(sqlOf("?query=본문"))
                .anyMatch(sql -> sql.contains("extracted_text"))
                .noneMatch(sql -> TEXT_NOT_IN_LIKE.matcher(sql).find()
                        || ALL_COLUMNS.matcher(sql).find());
    }

    @Test
    @DisplayName("버전이나 문서가 늘어도 쿼리 수는 같다: 상세 4개, 목록 5개, 검색 6개")
    void queryCount() throws Exception {
        Long documentId = addDocument("RESUME", "이력서");
        assertThat(sqlOf("/" + documentId)).hasSize(4);
        assertThat(sqlOf("")).hasSize(5);
        assertThat(sqlOf("?query=본문")).hasSize(6);

        for (int versionNo = 2; versionNo <= 5; versionNo++) {
            fixture.addVersion(documentId, versionNo, null, "본문");
        }
        for (int i = 0; i < 19; i++) {
            addDocument("ETC", "문서" + i);
        }
        assertThat(sqlOf("/" + documentId)).hasSize(4);
        assertThat(sqlOf("")).hasSize(5);
        assertThat(sqlOf("?query=본문")).hasSize(6);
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

    private ResultActions search(String query, String docType) throws Exception {
        return perform(get("/api/v1/documents").param("query", query).param("docType", docType));
    }

    /** 토큰 검사를 건너뛰고 로그인한 것으로 한다. */
    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }

    private static ResultMatcher names(String... names) {
        return jsonPath("$.data.items[*].name", contains(names));
    }

    /** nextCursor 를 따라 마지막 쪽까지 넘기며 문서 이름을 모은다. */
    private List<String> allNames(String parameters) throws Exception {
        List<String> names = new ArrayList<>();
        String cursor = "";
        while (cursor != null) {
            String body = call("?" + parameters + "&cursor=" + cursor)
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            names.addAll(JsonPath.<List<String>>read(body, "$.data.items[*].name"));
            cursor = JsonPath.read(body, "$.data.nextCursor");
            assertThat(JsonPath.<Boolean>read(body, "$.data.hasNext")).isEqualTo(cursor != null);
            assertThat(names).as("쪽 넘기기가 끝나지 않음").hasSizeLessThan(100);
        }
        return names;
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
