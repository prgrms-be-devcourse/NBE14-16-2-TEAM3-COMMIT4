package com.back.domain.document.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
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
import java.text.Normalizer;
import java.util.List;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.skyscreamer.jsonassert.JSONAssert;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/** 버전 비교 (명세 3-10). */
@IntegrationTest
@AutoConfigureMockMvc
class DocumentCompareTest {

    private static final int MAX_TEXT_LENGTH = 200_000;
    private static final int MAX_LINES = 10_000;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private Long userId;
    private Long documentId;
    private int lastVersionNo;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        documentId = fixture.addDocument(userId, "RESUME", "이력서");
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("토큰이 없으면 401")
    void loginRequired() throws Exception {
        mockMvc.perform(get("/api/v1/documents/1/compare?from=1&to=2"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
    }

    @Test
    @DisplayName("명세 3-10 의 예시와 같은 모양으로 더한 줄과 뺀 줄을 준다")
    void example() throws Exception {
        Long from = addVersion("경력 사항\nOO회사 인턴 3개월");
        Long to = addVersion("경력 사항\nOO회사 인턴 6개월, 결제 API 개발");

        compare(from, to, "CHANGES")
                .andExpect(status().isOk())
                .andExpect(content().json("""
                        {"success": true, "data": {
                          "from": {"id": %d, "versionNo": 1},
                          "to": {"id": %d, "versionNo": 2},
                          "lines": [
                            {"type": "SAME", "text": "경력 사항"},
                            {"type": "REMOVED", "text": "OO회사 인턴 3개월"},
                            {"type": "ADDED", "text": "OO회사 인턴 6개월, 결제 API 개발"}
                          ]}}
                        """.formatted(from, to), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("CHANGES 는 바뀐 줄과 앞뒤 2줄만 주고 생략한 줄 수를 알려 준다. 가까운 두 곳은 이어서 준다")
    void changes() throws Exception {
        Long from = addVersion("1\n2\n3\n4\n옛\n6\n7\n8\n9\n옛2\n11\n12\n13");
        Long to = addVersion("1\n2\n3\n4\n새\n6\n7\n8\n9\n11\n12\n13");

        expectLines(compare(from, to, "CHANGES"), """
                {"type": "SKIPPED", "count": 2},
                {"type": "SAME", "text": "3"}, {"type": "SAME", "text": "4"},
                {"type": "REMOVED", "text": "옛"}, {"type": "ADDED", "text": "새"},
                {"type": "SAME", "text": "6"}, {"type": "SAME", "text": "7"},
                {"type": "SAME", "text": "8"}, {"type": "SAME", "text": "9"},
                {"type": "REMOVED", "text": "옛2"},
                {"type": "SAME", "text": "11"}, {"type": "SAME", "text": "12"},
                {"type": "SKIPPED", "count": 1}
                """);
    }

    @Test
    @DisplayName("CHANGES 는 멀리 떨어진 두 곳 사이도 생략한다")
    void changesFarApart() throws Exception {
        Long from = addVersion("옛\n2\n3\n4\n5\n6\n옛2");
        Long to = addVersion("2\n3\n4\n5\n6");

        expectLines(compare(from, to, "CHANGES"), """
                {"type": "REMOVED", "text": "옛"},
                {"type": "SAME", "text": "2"}, {"type": "SAME", "text": "3"},
                {"type": "SKIPPED", "count": 1},
                {"type": "SAME", "text": "5"}, {"type": "SAME", "text": "6"},
                {"type": "REMOVED", "text": "옛2"}
                """);
    }

    @Test
    @DisplayName("FULL 은 생략 없이 모두 준다")
    void full() throws Exception {
        Long from = addVersion("1\n2\n3\n4\n5");
        Long to = addVersion("1\n2\n3\n4\n5\n6");

        expectLines(compare(from, to, "FULL"), """
                {"type": "SAME", "text": "1"}, {"type": "SAME", "text": "2"}, {"type": "SAME", "text": "3"},
                {"type": "SAME", "text": "4"}, {"type": "SAME", "text": "5"}, {"type": "ADDED", "text": "6"}
                """);
    }

    @Test
    @DisplayName("같은 버전끼리도 된다. 바뀐 곳이 없으면 CHANGES 는 SKIPPED 한 줄, FULL 은 모두 SAME 이다. mode 의 기본값은 CHANGES 다")
    void noChanges() throws Exception {
        Long version = addVersion("1\n2");

        expectLines(call(documentId, "from=" + version + "&to=" + version), "{\"type\": \"SKIPPED\", \"count\": 2}");
        expectLines(
                compare(version, version, "FULL"),
                "{\"type\": \"SAME\", \"text\": \"1\"}, {\"type\": \"SAME\", \"text\": \"2\"}");
    }

    @Test
    @DisplayName("줄 앞뒤 공백, 빈 줄, 줄바꿈 방식은 무시하고 줄 안의 공백은 비교한다")
    void whitespace() throws Exception {
        Long from = addVersion("경력 사항 \r\n\r\n\u00a0\r\n\t인턴\u00a0\r결제 API");
        Long to = addVersion("경력 사항\n인턴\n결제  API");

        expectLines(compare(from, to, "FULL"), """
                {"type": "SAME", "text": "경력 사항"}, {"type": "SAME", "text": "인턴"},
                {"type": "REMOVED", "text": "결제 API"}, {"type": "ADDED", "text": "결제  API"}
                """);
    }

    @Test
    @DisplayName("다른 문서의 버전, 없는 버전, 남의 문서는 404")
    void notFound() throws Exception {
        Long mine = addVersion("본문");
        Long otherDocument = fixture.addDocument(userId, "RESUME", "다른 이력서");
        Long ofOtherDocument = fixture.addVersion(otherDocument, 1, null, "본문");
        Long strangerDocument = fixture.addDocument(fixture.createUser(), "RESUME", "남의 이력서");
        Long ofStranger = fixture.addVersion(strangerDocument, 1, null, "본문");

        expectError(compare(mine, ofOtherDocument, "FULL"), 404, "NOT_FOUND");
        expectError(compare(ofOtherDocument, mine, "FULL"), 404, "NOT_FOUND");
        expectError(compare(mine, Long.MAX_VALUE, "FULL"), 404, "NOT_FOUND");
        expectError(compare(mine, ofStranger, "FULL"), 404, "NOT_FOUND");
        expectError(call(strangerDocument, "from=" + ofStranger + "&to=" + ofStranger), 404, "NOT_FOUND");
    }

    @ParameterizedTest
    @ValueSource(strings = {"from=1&to=2&mode=ALL", "from=1", "to=1", "from=a&to=1"})
    @DisplayName("모르는 mode 와 빠지거나 숫자가 아닌 버전은 400")
    void badRequest(String query) throws Exception {
        expectError(call(documentId, query), 400, "VALIDATION_FAILED");
    }

    @Test
    @DisplayName("글자를 뽑지 못한 버전이 있으면 409 와 그 버전들의 id")
    void textNotExtracted() throws Exception {
        Long failed = addVersion(null);
        Long ok = addVersion("본문");
        Long failed2 = addVersion(null);

        expectError(compare(failed, ok, "FULL"), 409, "TEXT_NOT_EXTRACTED")
                .andExpect(jsonPath("$.error.details.versionIds", containsInAnyOrder(failed.intValue())));
        expectError(compare(failed, failed2, "FULL"), 409, "TEXT_NOT_EXTRACTED")
                .andExpect(jsonPath(
                        "$.error.details.versionIds", containsInAnyOrder(failed.intValue(), failed2.intValue())));
    }

    @Test
    @DisplayName("20만 자까지 비교하고, 한 글자라도 넘으면 본문을 읽지 않고 409")
    void textLengthLimit() throws Exception {
        Long ok = addVersion("가".repeat(MAX_TEXT_LENGTH));
        expectLines(compare(ok, ok, "CHANGES"), "{\"type\": \"SKIPPED\", \"count\": 1}");

        Long tooLong = addVersion("가".repeat(MAX_TEXT_LENGTH + 1));
        List<String> sql = sqlOf(() -> expectError(compare(ok, tooLong, "CHANGES"), 409, "COMPARE_TOO_LARGE")
                .andExpect(jsonPath("$.error.details.versionIds", containsInAnyOrder(tooLong.intValue()))));
        assertThat(sql).hasSize(1).first().asString().contains("length(").doesNotContain("extracted_text,");
    }

    @Test
    @Timeout(value = 60, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("빈 줄을 빼고 1만 줄까지 비교하고, 한 줄이라도 넘으면 409")
    void lineLimit() throws Exception {
        Long ok = addVersion("a\n\n".repeat(MAX_LINES));
        expectLines(compare(ok, ok, "CHANGES"), "{\"type\": \"SKIPPED\", \"count\": 10000}");

        Long tooLong = addVersion("a\n".repeat(MAX_LINES + 1));
        // 한 번에 2개까지만 비교하므로, 거절한 뒤 자리를 돌려주지 않으면 세 번째부터 멈춘다
        for (int i = 0; i < 3; i++) {
            expectError(compare(tooLong, ok, "CHANGES"), 409, "COMPARE_TOO_LARGE")
                    .andExpect(jsonPath("$.error.details.versionIds", containsInAnyOrder(tooLong.intValue())));
        }
    }

    @Test
    @DisplayName("한글이 자모로 풀린 글(NFD)과 합친 글(NFC)은 같은 줄로 보고, 합친 글자로 준다")
    void normalizesHangul() throws Exception {
        String text = "경력 사항\n결제 API 개발";
        Long nfd = addVersion(Normalizer.normalize(text, Normalizer.Form.NFD));
        Long nfc = addVersion(text);

        expectLines(compare(nfd, nfc, "CHANGES"), "{\"type\": \"SKIPPED\", \"count\": 2}");
        expectLines(compare(nfc, nfd, "FULL"), """
                {"type": "SAME", "text": "경력 사항"}, {"type": "SAME", "text": "결제 API 개발"}
                """);
    }

    @Test
    @DisplayName("글자 수 한도는 저장된 글로 센다. 자모로 풀려 20만 자를 넘은 글은 합치면 짧아져도 409 다")
    void textLengthLimitWithNfd() throws Exception {
        String nfd = Normalizer.normalize("각", Normalizer.Form.NFD); // 세 글자
        Long ok = addVersion("a");
        Long max = addVersion(nfd.repeat(MAX_TEXT_LENGTH / 3));
        Long over = addVersion(nfd.repeat(MAX_TEXT_LENGTH / 3 + 1));

        compare(ok, max, "FULL").andExpect(status().isOk());
        expectError(compare(ok, over, "FULL"), 409, "COMPARE_TOO_LARGE");
    }

    @Test
    @Timeout(value = 10, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    @DisplayName("글자에 붙는 기호를 뒤섞어 한도까지 채운 글도 금방 비교한다. 글 전체를 NFC 로 바꾸면 하나에 몇 초씩 걸린다")
    void combiningMarksAreFast() throws Exception {
        Long marks = addVersion("\u0301\u0316".repeat(MAX_TEXT_LENGTH / 2));

        for (int i = 0; i < 3; i++) {
            expectLines(compare(marks, marks, "CHANGES"), "{\"type\": \"SKIPPED\", \"count\": 1}");
        }
    }

    // ---------- 도우미 ----------

    private Long addVersion(String text) {
        return fixture.addVersion(documentId, ++lastVersionNo, null, text);
    }

    private ResultActions compare(Long from, Long to, String mode) throws Exception {
        return call(documentId, "from=" + from + "&to=" + to + "&mode=" + mode);
    }

    private ResultActions call(Long documentId, String query) throws Exception {
        return mockMvc.perform(get("/api/v1/documents/" + documentId + "/compare?" + query)
                .with(authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }

    /** lines 가 정확히 이것이어야 한다. 순서와 없는 칸까지 본다. */
    private static void expectLines(ResultActions result, String lines) throws Exception {
        result.andExpect(status().isOk())
                .andExpect(jsonPath("$.data.lines").isArray())
                .andExpect(r -> JSONAssert.assertEquals(
                        "[" + lines + "]",
                        new JSONObject(r.getResponse().getContentAsString())
                                .getJSONObject("data")
                                .getJSONArray("lines")
                                .toString(),
                        true));
    }

    private static ResultActions expectError(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(jsonPath("$.error.code").value(code));
    }

    private interface Request {
        void run() throws Exception;
    }

    /** 요청을 처리하는 동안 하이버네이트가 실행한 SQL. */
    private static List<String> sqlOf(Request request) throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger("org.hibernate.SQL");
        Level before = logger.getLevel();
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.setLevel(Level.DEBUG);
        logger.addAppender(appender);
        try {
            request.run();
        } finally {
            logger.detachAppender(appender);
            logger.setLevel(before);
        }
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }
}
