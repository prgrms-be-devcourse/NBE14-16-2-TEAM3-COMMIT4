package com.back.domain.document.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.entity.DocType;
import com.back.domain.document.service.BaseDocumentService;
import com.back.domain.document.support.DocumentFixture;
import com.back.global.exception.BusinessException;
import com.back.global.exception.ErrorCode;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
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
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 베이스 문서 보기와 정하기. 검토 결과를 만드는 API 가 아직 없어서(CM4-10) 결과 행은 SQL 로 넣는다. */
@IntegrationTest
@AutoConfigureMockMvc
class BaseDocumentControllerTest {

    private static final String NONE = """
            {"success": true, "data": {"RESUME": null, "PORTFOLIO": null, "COVER_LETTER": null}}
            """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private BaseDocumentService baseDocumentService;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private Long userId;
    private Long documentId;
    private Long v1;
    private Long v2;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        documentId = fixture.addDocument(userId, "RESUME", "백엔드 이력서");
        v1 = fixture.addVersion(documentId, 1, null, "본문");
        v2 = fixture.addVersion(documentId, 2, null, "본문");
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("베이스가 없으면 세 종류 모두 null 이다. 기타는 나오지 않고 남의 베이스도 보이지 않는다")
    void none() throws Exception {
        Long other = fixture.createUser();
        Long others = fixture.addVersion(fixture.addDocument(other, "RESUME", "남의 이력서"), 1, null, null);
        fixture.addReview(others, "AI");
        fixture.setBase(other, "RESUME", others);

        getBases().andExpect(status().isOk()).andExpect(content().json(NONE, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("검토한 버전을 베이스로 정하면 명세 3-11 모양을 주고, 보기, 목록, 상세에도 보인다")
    void set() throws Exception {
        Long reviewId = fixture.addReview(v2, "AI");
        jdbc.update("update normalized_documents set created_at = '2026-12-20 21:01:00' where id = ?", reviewId);
        String expected = """
                {"success": true, "data": {
                  "RESUME": {
                    "documentId": %d, "documentName": "백엔드 이력서", "versionId": %d, "versionNo": 2,
                    "review": {"id": %d, "method": "AI", "status": "DONE", "normalizedAt": "2026-12-20T21:01:00+09:00"}
                  },
                  "PORTFOLIO": null,
                  "COVER_LETTER": null
                }}
                """.formatted(documentId, v2, reviewId);

        setBase("RESUME", v2).andExpect(status().isOk()).andExpect(content().json(expected, JsonCompareMode.STRICT));

        getBases().andExpect(content().json(expected, JsonCompareMode.STRICT));
        call(get("/api/v1/documents"))
                .andExpect(jsonPath("$.data.items[0].isBase").value(true));
        call(get("/api/v1/documents/" + documentId))
                .andExpect(jsonPath("$.data.versions[0].isBase").value(true))
                .andExpect(jsonPath("$.data.versions[0].deletable").value(false))
                .andExpect(jsonPath("$.data.versions[1].isBase").value(false));
    }

    @Test
    @DisplayName("같은 문서의 다른 버전, 다른 문서로 바꾸면 이전 베이스가 풀린다. 풀린 버전은 지울 수 있다")
    void change() throws Exception {
        fixture.addReview(v1, "MANUAL");
        fixture.addReview(v2, "AI");
        Long another = fixture.addVersion(fixture.addDocument(userId, "RESUME", "다른 이력서"), 1, null, null);
        fixture.addReview(another, "AI");

        for (Long versionId : List.of(v1, v2, another)) {
            setBase("RESUME", versionId)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.RESUME.versionId").value(versionId));
            assertThat(bases()).isEqualTo(List.of(Map.of("doc_type", "RESUME", "document_version_id", versionId)));
        }

        call(delete("/api/v1/documents/" + documentId + "/versions/" + v1)).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("종류마다 따로 정해지고, 남의 베이스는 바뀌지 않는다")
    void eachType() throws Exception {
        Long other = fixture.createUser();
        Long others = fixture.addVersion(fixture.addDocument(other, "RESUME", "남의 이력서"), 1, null, null);
        fixture.setBase(other, "RESUME", others);
        fixture.addReview(v1, "AI");
        setBase("RESUME", v1).andExpect(status().isOk());

        for (String docType : List.of("PORTFOLIO", "COVER_LETTER")) {
            Long versionId = fixture.addVersion(fixture.addDocument(userId, docType, "문서"), 1, null, null);
            fixture.addReview(versionId, "MANUAL");
            setBase(docType, versionId)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data." + docType + ".versionId").value(versionId))
                    .andExpect(jsonPath("$.data." + docType + ".review.method").value("MANUAL"))
                    .andExpect(jsonPath("$.data.RESUME.versionId").value(v1));
        }

        assertThat(bases()).hasSize(3);
        assertThat(jdbc.queryForObject(
                        "select document_version_id from base_documents where user_id = ?", Long.class, other))
                .isEqualTo(others);
    }

    @Test
    @DisplayName("같은 버전을 다시 보내면 200 이고 지금 상태를 그대로 준다")
    void sameVersion() throws Exception {
        fixture.addReview(v1, "AI");
        String first = setBase("RESUME", v1).andReturn().getResponse().getContentAsString();

        setBase("RESUME", v1).andExpect(status().isOk()).andExpect(content().json(first, JsonCompareMode.STRICT));

        assertThat(bases()).hasSize(1);
    }

    @Test
    @DisplayName("검토 결과가 없는 버전은 409 REVIEW_REQUIRED 이고 베이스는 그대로다")
    void reviewRequired() throws Exception {
        fixture.addReview(v1, "AI");
        setBase("RESUME", v1).andExpect(status().isOk());

        expectError(setBase("RESUME", v2), 409, "REVIEW_REQUIRED");

        assertThat(bases()).isEqualTo(List.of(Map.of("doc_type", "RESUME", "document_version_id", v1)));
    }

    @Test
    @DisplayName("버전의 종류가 주소의 종류와 다르면 400 DOC_TYPE_MISMATCH")
    void docTypeMismatch() throws Exception {
        fixture.addReview(v1, "AI");
        Long etc = fixture.addVersion(fixture.addDocument(userId, "ETC", "기타"), 1, null, null);

        expectError(setBase("PORTFOLIO", v1), 400, "DOC_TYPE_MISMATCH")
                .andExpect(jsonPath("$.error.message").value("이 종류의 베이스로 정할 수 없는 문서예요."));
        expectError(setBase("RESUME", etc), 400, "DOC_TYPE_MISMATCH");

        assertThat(bases()).isEmpty();
    }

    @Test
    @DisplayName("기타, 모르는 종류, 빈 버전 id 는 400 VALIDATION_FAILED")
    void invalidInput() throws Exception {
        Long etc = fixture.addVersion(fixture.addDocument(userId, "ETC", "기타"), 1, null, null);
        fixture.addReview(etc, "AI");

        expectError(setBase("ETC", etc), 400, "VALIDATION_FAILED");
        expectError(setBase("LETTER", v1), 400, "VALIDATION_FAILED");
        expectError(setBase("RESUME", null), 400, "VALIDATION_FAILED")
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("documentVersionId"));

        assertThat(bases()).isEmpty();
    }

    @Test
    @DisplayName("없는 버전과 남의 버전은 404")
    void notFound() throws Exception {
        Long others = fixture.addVersion(fixture.addDocument(fixture.createUser(), "RESUME", "남의 이력서"), 1, null, null);
        fixture.addReview(others, "AI");

        expectError(setBase("RESUME", Long.MAX_VALUE), 404, "NOT_FOUND");
        expectError(setBase("RESUME", others), 404, "NOT_FOUND");

        assertThat(fixture.count("base_documents")).isZero();
    }

    @Test
    @DisplayName("베이스 문서를 지우면 그 종류가 다시 null 이 된다")
    void deleteBaseDocument() throws Exception {
        fixture.addReview(v1, "AI");
        setBase("RESUME", v1).andExpect(status().isOk());

        call(delete("/api/v1/documents/" + documentId))
                .andExpect(jsonPath("$.data.clearedBaseType").value("RESUME"));

        getBases().andExpect(content().json(NONE, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("토큰이 없거나 탈퇴한 사용자면 401")
    void loginRequired() throws Exception {
        expectError(mockMvc.perform(get("/api/v1/base-documents")), 401, "LOGIN_REQUIRED");
        expectError(mockMvc.perform(setRequest("RESUME", v1)), 401, "LOGIN_REQUIRED");

        assertThatThrownBy(() -> baseDocumentService.set(Long.MAX_VALUE, DocType.RESUME, v1))
                .isInstanceOfSatisfying(
                        BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.LOGIN_REQUIRED));
    }

    private List<Map<String, Object>> bases() {
        return jdbc.queryForList("select doc_type, document_version_id from base_documents where user_id = ?", userId);
    }

    private ResultActions getBases() throws Exception {
        return call(get("/api/v1/base-documents"));
    }

    private ResultActions setBase(String docType, Long versionId) throws Exception {
        return call(setRequest(docType, versionId));
    }

    private static MockHttpServletRequestBuilder setRequest(String docType, Long versionId) {
        return put("/api/v1/base-documents/" + docType)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"documentVersionId\": " + versionId + "}");
    }

    private static ResultActions expectError(ResultActions result, int status, String code) throws Exception {
        return result.andExpect(status().is(status))
                .andExpect(jsonPath("$.error.code").value(code));
    }

    private ResultActions call(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }
}
