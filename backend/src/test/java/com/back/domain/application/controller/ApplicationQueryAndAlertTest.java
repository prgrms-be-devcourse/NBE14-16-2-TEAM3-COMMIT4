package com.back.domain.application.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.back.domain.application.repository.ApplicationRepository;
import com.back.domain.application.service.ApplicationService;
import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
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
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@IntegrationTest
@AutoConfigureMockMvc
class ApplicationQueryAndAlertTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationService applicationService;

    @Autowired
    private ApplicationRepository applicationRepository;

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
    @DisplayName("목록은 최근에 담은 순이고, nextCursor 를 따라가면 모든 지원이 한 번씩 나온다")
    void paging() throws Exception {
        List<Long> saved = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            saved.add(add("PREPARING"));
        }

        String first = body(get("/api/v1/applications?size=2"));
        assertThat(ids(first, "$.data.items[*].id")).containsExactly(saved.get(4), saved.get(3));
        assertThat(JsonPath.<Boolean>read(first, "$.data.hasNext")).isTrue();
        assertThat(JsonPath.<String>read(first, "$.data.nextCursor"))
                .isEqualTo(saved.get(3).toString());

        String second = body(get("/api/v1/applications?size=2&cursor=" + saved.get(3)));
        assertThat(ids(second, "$.data.items[*].id")).containsExactly(saved.get(2), saved.get(1));

        String last = body(get("/api/v1/applications?size=2&cursor=" + saved.get(1)));
        assertThat(ids(last, "$.data.items[*].id")).containsExactly(saved.get(0));
        assertThat(JsonPath.<Boolean>read(last, "$.data.hasNext")).isFalse();
        assertThat(JsonPath.<Object>read(last, "$.data.nextCursor")).isNull();
        assertThat(JsonPath.<Integer>read(last, "$.data.totalCount")).isEqualTo(5);
    }

    @Test
    @DisplayName("상태를 고르면 items 와 totalCount 만 바뀌고 countsByStatus 는 그대로다")
    void statusFilter() throws Exception {
        Long first = add("APPLIED");
        add("PREPARING");
        Long second = add("APPLIED");
        add("REJECTED");

        String applied = body(get("/api/v1/applications?status=APPLIED"));
        String all = body(get("/api/v1/applications"));
        String none = body(get("/api/v1/applications?status=INTERVIEW"));

        assertThat(ids(applied, "$.data.items[*].id")).containsExactly(second, first);
        assertThat(JsonPath.<Integer>read(applied, "$.data.totalCount")).isEqualTo(2);
        assertThat(JsonPath.<Integer>read(all, "$.data.totalCount")).isEqualTo(4);
        assertThat(JsonPath.<Integer>read(none, "$.data.totalCount")).isZero();
        for (String response : List.of(applied, all, none)) {
            assertThat(JsonPath.<Map<String, Integer>>read(response, "$.data.countsByStatus"))
                    .containsExactly(
                            Map.entry("PREPARING", 1),
                            Map.entry("APPLIED", 2),
                            Map.entry("DOC_PASSED", 0),
                            Map.entry("INTERVIEW", 0),
                            Map.entry("FINAL_PASSED", 0),
                            Map.entry("REJECTED", 1));
        }
    }

    @Test
    @DisplayName("보드는 지원이 없어도 여섯 칸을 모두 빈 배열로 준다")
    void emptyBoard() throws Exception {
        perform(get("/api/v1/applications/board"))
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"success": true, "data": {"PREPARING": [], "APPLIED": [], "DOC_PASSED": [],
                         "INTERVIEW": [], "FINAL_PASSED": [], "REJECTED": []}}
                        """));
    }

    @Test
    @DisplayName("보드는 상태별로 나누고 칸 안에서는 최근에 담은 순이다")
    void board() throws Exception {
        Long older = add("INTERVIEW");
        Long preparing = add("PREPARING");
        Long newer = add("INTERVIEW");

        String board = body(get("/api/v1/applications/board"));

        assertThat(JsonPath.<Map<String, Object>>read(board, "$.data").keySet())
                .containsExactly("PREPARING", "APPLIED", "DOC_PASSED", "INTERVIEW", "FINAL_PASSED", "REJECTED");
        assertThat(ids(board, "$.data.PREPARING[*].id")).containsExactly(preparing);
        assertThat(ids(board, "$.data.INTERVIEW[*].id")).containsExactly(newer, older);
        assertThat(ids(board, "$.data.APPLIED[*].id")).isEmpty();
    }

    @Test
    @DisplayName("남의 지원은 목록, 보드, 개수에 없고 알림을 바꾸려 하면 404 이며 값이 그대로다")
    void othersApplications() throws Exception {
        Long mine = add("PREPARING");
        Long others = fixture.addApplication(fixture.createUser(), "남의회사", "남의공고", "PREPARING");

        String list = body(get("/api/v1/applications"));
        String board = body(get("/api/v1/applications/board"));

        assertThat(ids(list, "$.data.items[*].id")).containsExactly(mine);
        assertThat(JsonPath.<Integer>read(list, "$.data.totalCount")).isEqualTo(1);
        assertThat(JsonPath.<Integer>read(list, "$.data.countsByStatus.PREPARING"))
                .isEqualTo(1);
        assertThat(ids(board, "$.data.PREPARING[*].id")).containsExactly(mine);
        perform(alert(others, "{\"deadlineAlertOn\": false}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        assertThat(alertOn(others)).isTrue();
    }

    @Test
    @DisplayName("붙인 문서는 종류 칸마다 이름과 출발 버전을 주고, 수정본이 있으면 공고 안 버전도 적는다")
    void documentLabels() throws Exception {
        Long both = add("PREPARING");
        attach(both, "RESUME", "내 이력서", 3, 1);
        attach(both, "COVER_LETTER", "내 자소서", 3, 2);
        Long portfolio = add("PREPARING");
        attach(portfolio, "PORTFOLIO", "내 포트폴리오", 1, 1);

        perform(get("/api/v1/applications"))
                .andExpect(jsonPath("$.data.items[0].documents.PORTFOLIO.documentName")
                        .value("내 포트폴리오"))
                .andExpect(jsonPath("$.data.items[0].documents.PORTFOLIO.label").value("v1에서 시작"))
                .andExpect(jsonPath("$.data.items[0].documents.RESUME").isEmpty())
                .andExpect(jsonPath("$.data.items[0].documents.COVER_LETTER").isEmpty())
                .andExpect(jsonPath("$.data.items[1].documents.RESUME.documentName")
                        .value("내 이력서"))
                .andExpect(jsonPath("$.data.items[1].documents.RESUME.label").value("v3에서 시작"))
                .andExpect(
                        jsonPath("$.data.items[1].documents.COVER_LETTER.label").value("v3에서 시작, 공고 안 v2"))
                .andExpect(jsonPath("$.data.items[1].documents.PORTFOLIO").isEmpty());
        perform(get("/api/v1/applications/board"))
                .andExpect(jsonPath("$.data.PREPARING[1].documents.COVER_LETTER.label")
                        .value("v3에서 시작, 공고 안 v2"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PREPARING", "APPLIED", "DOC_PASSED", "INTERVIEW", "FINAL_PASSED", "REJECTED"})
    @DisplayName("어느 상태에서나 마감 알림을 끄고 켤 수 있고, 붙인 문서까지 담은 요약을 준다")
    void changeAlert(String applicationStatus) throws Exception {
        Long applicationId = add(applicationStatus);
        attach(applicationId, "RESUME", "내 이력서", 2, 1);

        perform(alert(applicationId, "{\"deadlineAlertOn\": false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(applicationId))
                .andExpect(jsonPath("$.data.status").value(applicationStatus))
                .andExpect(jsonPath("$.data.deadlineAlertOn").value(false))
                .andExpect(jsonPath("$.data.posting.companyName").value("회사"))
                .andExpect(jsonPath("$.data.documents.RESUME.label").value("v2에서 시작"));
        assertThat(alertOn(applicationId)).isFalse();

        perform(alert(applicationId, "{\"deadlineAlertOn\": true}"))
                .andExpect(jsonPath("$.data.deadlineAlertOn").value(true));
        assertThat(alertOn(applicationId)).isTrue();
    }

    @Test
    @DisplayName("deadlineAlertOn 이 없으면 400, 없는 지원이면 404 다")
    void invalidAlertRequest() throws Exception {
        Long applicationId = add("PREPARING");

        perform(alert(applicationId, "{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("deadlineAlertOn"));
        perform(alert(Long.MAX_VALUE, "{\"deadlineAlertOn\": false}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        assertThat(alertOn(applicationId)).isTrue();
    }

    @Test
    @DisplayName("알림을 바꿔도 지원을 읽은 뒤에 다른 트랜잭션이 바꾼 상태는 남는다")
    void keepsConcurrentStatusChange() {
        Long applicationId = add("PREPARING");

        transactionTemplate.executeWithoutResult(tx -> {
            assertThat(applicationRepository.findByIdAndUserId(applicationId, userId))
                    .isPresent();
            // 다른 스레드라서 다른 연결에서 바로 커밋된다
            CompletableFuture.runAsync(
                            () -> jdbc.update("update applications set status = 'APPLIED' where id = ?", applicationId))
                    .join();
            applicationService.changeDeadlineAlert(userId, applicationId, false);
        });

        assertThat(jdbc.queryForObject("select status from applications where id = ?", String.class, applicationId))
                .isEqualTo("APPLIED");
        assertThat(alertOn(applicationId)).isFalse();
    }

    @Test
    @DisplayName("지원과 붙인 문서가 늘어도 쿼리 수는 같다: 목록 3개, 보드 2개")
    void queryCount() throws Exception {
        attach(add("PREPARING"), "RESUME", "이력서", 1, 1);
        assertThat(sqlOf("/api/v1/applications")).hasSize(3);
        assertThat(sqlOf("/api/v1/applications/board")).hasSize(2);

        for (int i = 0; i < 19; i++) {
            Long applicationId = add("APPLIED");
            attach(applicationId, "RESUME", "이력서" + i, 2, 2);
            attach(applicationId, "PORTFOLIO", "포트폴리오" + i, 1, 1);
        }
        assertThat(sqlOf("/api/v1/applications")).hasSize(3);
        assertThat(sqlOf("/api/v1/applications/board")).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"size=0", "size=51", "status=UNKNOWN"})
    @DisplayName("size 가 범위를 벗어나거나 없는 상태면 400 이다")
    void invalidParameter(String parameter) throws Exception {
        perform(get("/api/v1/applications?" + parameter))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("로그인하지 않으면 401 이다")
    void loginRequired() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                get("/api/v1/applications"),
                get("/api/v1/applications/board"),
                alert(1L, "{\"deadlineAlertOn\": false}"))) {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
        }
    }

    private Long add(String applicationStatus) {
        return fixture.addApplication(userId, "회사", "공고", applicationStatus);
    }

    private void attach(Long applicationId, String docType, String name, int sourceVersionNo, int lastVersionNo) {
        Long documentId = fixture.addDocument(userId, docType, name);
        fixture.attach(applicationId, docType, fixture.addVersion(documentId, sourceVersionNo, null, "본문"));
        jdbc.update(
                "update application_documents set last_version_no = ? where application_id = ? and doc_type = ?",
                lastVersionNo,
                applicationId,
                docType);
    }

    private boolean alertOn(Long applicationId) {
        return jdbc.queryForObject(
                "select deadline_alert_on from applications where id = ?", Boolean.class, applicationId);
    }

    private static MockHttpServletRequestBuilder alert(Long applicationId, String json) {
        return patch("/api/v1/applications/" + applicationId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return perform(request)
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private static List<Long> ids(String body, String path) {
        return JsonPath.<List<Number>>read(body, path).stream()
                .map(Number::longValue)
                .toList();
    }

    private List<String> sqlOf(String path) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger("org.hibernate.SQL");
        Level before = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
        try {
            perform(get(path)).andExpect(status().isOk());
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }
}
