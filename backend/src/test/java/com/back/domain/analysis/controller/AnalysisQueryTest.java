package com.back.domain.analysis.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@IntegrationTest
@AutoConfigureMockMvc
class AnalysisQueryTest {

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
    @DisplayName("내 분석 결과가 열린다")
    void detail() throws Exception {
        Long postingId = posting("토스", "Server Developer");
        Long applicationId = fixture.addApplication(userId, postingId);
        Long analysisId = done(userId, postingId, applicationId);
        Long requirementId = requirement(postingId, "REQUIRED", "Java 3년 이상");
        fixture.insert(
                "insert into tailored_analysis_items (analysis_id, requirement_id, requirement_kind, result,"
                        + " posting_quote, document_quote, evidence_doc_type) values (?, ?, 'REQUIRED', 'CONFIRMED',"
                        + " 'Java 3년 이상', '결제 서버 3년 운영', 'RESUME')",
                analysisId,
                requirementId);
        item(analysisId, requirement(postingId, "REQUIRED", "AWS"), "REQUIRED", "AWS 운영 경험", "써 보세요", "RESUME");
        document(analysisId, "RESUME", fixture.addFile(userId), "이력서 v3");

        open(analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(analysisId))
                .andExpect(jsonPath("$.data.postingId").value(postingId))
                .andExpect(jsonPath("$.data.applicationId").value(applicationId))
                .andExpect(jsonPath("$.data.status").value("DONE"))
                .andExpect(jsonPath("$.data.unavailableReason").value((Object) null))
                .andExpect(jsonPath("$.data.requiredMatchRate").value(75.0))
                .andExpect(jsonPath("$.data.verdict").value("GOOD"))
                .andExpect(jsonPath("$.data.items[0].requirementId").value(requirementId))
                .andExpect(jsonPath("$.data.items[0].kind").value("REQUIRED"))
                .andExpect(jsonPath("$.data.items[0].result").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.items[0].postingQuote").value("Java 3년 이상"))
                .andExpect(jsonPath("$.data.items[0].evidence.docType").value("RESUME"))
                .andExpect(jsonPath("$.data.items[0].evidence.quote").value("결제 서버 3년 운영"))
                .andExpect(jsonPath("$.data.items[0].suggestion").value((Object) null))
                .andExpect(jsonPath("$.data.items[1].evidence").value((Object) null))
                .andExpect(jsonPath("$.data.items[1].suggestion.docType").value("RESUME"))
                .andExpect(jsonPath("$.data.items[1].suggestion.text").value("써 보세요"))
                .andExpect(jsonPath("$.data.documents[0].docType").value("RESUME"))
                .andExpect(jsonPath("$.data.documents[0].label").value("이력서 v3"))
                .andExpect(jsonPath("$.data.documents[0].fileAvailable").value(true))
                .andExpect(jsonPath("$.data.createdAt").value("2026-12-21T10:00:00+09:00"));
    }

    @Test
    @DisplayName("남의 분석과 없는 분석은 404 다")
    void othersResult() throws Exception {
        Long otherId = fixture.createUser();
        Long analysisId = done(otherId, posting("토스", "Server Developer"), null);

        open(analysisId)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        open(Long.MAX_VALUE).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("항목은 필수, 우대, 인재상 순서이고 같은 종류는 저장한 순서다")
    void itemOrder() throws Exception {
        Long postingId = posting("토스", "Server Developer");
        Long analysisId = done(userId, postingId, null);
        for (String[] each :
                new String[][] {{"TALENT", "협업"}, {"PREFERRED", "우대"}, {"REQUIRED", "필수1"}, {"REQUIRED", "필수2"}}) {
            item(analysisId, requirement(postingId, each[0], each[1]), each[0], each[1], null, null);
        }

        open(analysisId)
                .andExpect(jsonPath("$.data.items[*].postingQuote", Matchers.contains("필수1", "필수2", "우대", "협업")));
    }

    @Test
    @DisplayName("공고 요건을 다시 정리해 지워져도 열리고 공고 문장은 남는다")
    void deletedRequirement() throws Exception {
        Long postingId = posting("토스", "Server Developer");
        Long analysisId = done(userId, postingId, null);
        item(analysisId, requirement(postingId, "REQUIRED", "AWS"), "REQUIRED", "AWS 운영 경험", null, null);
        jdbc.update("delete from posting_requirements where posting_id = ?", postingId);

        open(analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].requirementId").value((Object) null))
                .andExpect(jsonPath("$.data.items[0].postingQuote").value("AWS 운영 경험"));
    }

    @Test
    @DisplayName("파일이 지워져도 열리고 이름은 남으며 fileAvailable 은 false 다. 문서는 이력서, 포트폴리오, 자기소개서 순이다")
    void deletedFile() throws Exception {
        Long analysisId = done(userId, posting("토스", "Server Developer"), null);
        Long fileId = fixture.addFile(userId);
        document(analysisId, "COVER_LETTER", fixture.addFile(userId), "자기소개서 v1");
        document(analysisId, "PORTFOLIO", fixture.addFile(userId), "포트폴리오 v2");
        document(analysisId, "RESUME", fileId, "이력서 v3");
        jdbc.update("delete from stored_files where id = ?", fileId);

        open(analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.documents[*].label", Matchers.contains("이력서 v3", "포트폴리오 v2", "자기소개서 v1")))
                .andExpect(jsonPath("$.data.documents[*].fileAvailable", Matchers.contains(false, true, true)));
    }

    @Test
    @DisplayName("분석할 수 없었던 결과도 이유와 함께 열린다")
    void unavailable() throws Exception {
        Long analysisId = unavailable(posting("토스", "Server Developer"), "필수 요건이 없어요.");

        open(analysisId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.data.unavailableReason").value("필수 요건이 없어요."))
                .andExpect(jsonPath("$.data.requiredMatchRate").value((Object) null))
                .andExpect(jsonPath("$.data.verdict").value((Object) null))
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.documents").isEmpty());
    }

    @Test
    @DisplayName("목록은 내 분석만 최신 순으로 주고, 문서 이름은 이력서, 포트폴리오, 자기소개서 순이다")
    void list() throws Exception {
        Long postingId = posting("토스", "Server Developer");
        Long oldId = done(userId, postingId, null);
        document(oldId, "PORTFOLIO", fixture.addFile(userId), "포트폴리오 v2");
        document(oldId, "RESUME", fixture.addFile(userId), "이력서 v3");
        Long newId = unavailable(postingId, "필수 요건이 없어요.");
        done(fixture.createUser(), postingId, null);

        search().andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", Matchers.contains(newId.intValue(), oldId.intValue())))
                .andExpect(jsonPath("$.data.items[0].status").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.data.items[0].requiredMatchRate").value((Object) null))
                .andExpect(jsonPath("$.data.items[0].documentLabels").isEmpty())
                .andExpect(jsonPath("$.data.items[1].postingId").value(postingId))
                .andExpect(jsonPath("$.data.items[1].companyName").value("토스"))
                .andExpect(jsonPath("$.data.items[1].postingTitle").value("Server Developer"))
                .andExpect(jsonPath("$.data.items[1].status").value("DONE"))
                .andExpect(jsonPath("$.data.items[1].requiredMatchRate").value(75.0))
                .andExpect(jsonPath("$.data.items[1].verdict").value("GOOD"))
                .andExpect(jsonPath("$.data.items[1].documentLabels", Matchers.contains("이력서 v3", "포트폴리오 v2")))
                .andExpect(jsonPath("$.data.items[1].createdAt").value("2026-12-21T10:00:00+09:00"))
                .andExpect(jsonPath("$.data.nextCursor").value((Object) null))
                .andExpect(jsonPath("$.data.hasNext").value(false));
    }

    @Test
    @DisplayName("분석이 하나도 없으면 빈 목록이다")
    void emptyList() throws Exception {
        search().andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.nextCursor").value((Object) null))
                .andExpect(jsonPath("$.data.hasNext").value(false));
    }

    @Test
    @DisplayName("nextCursor 로 끝까지 이어 받으면 빠지거나 겹치는 것이 없다")
    void paging() throws Exception {
        Long postingId = posting("토스", "Server Developer");
        List<Integer> saved = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            saved.addFirst(done(userId, postingId, null).intValue());
        }

        List<Integer> received = new ArrayList<>();
        List<Integer> pageSizes = new ArrayList<>();
        String cursor = null;
        do {
            ResultActions result = cursor == null ? search("size", "2") : search("size", "2", "cursor", cursor);
            String body = result.andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString(StandardCharsets.UTF_8);
            List<Integer> ids = JsonPath.read(body, "$.data.items[*].id");
            received.addAll(ids);
            pageSizes.add(ids.size());
            cursor = JsonPath.read(body, "$.data.nextCursor");
            assertThat(JsonPath.<Boolean>read(body, "$.data.hasNext")).isEqualTo(cursor != null);
        } while (cursor != null && pageSizes.size() < 10);

        assertThat(received).isEqualTo(saved);
        assertThat(pageSizes).containsExactly(2, 2, 1);
    }

    @Test
    @DisplayName("size 가 1~50 밖이거나 cursor 가 숫자가 아니면 400 이다")
    void invalidPaging() throws Exception {
        search("size", "0").andExpect(status().isBadRequest());
        search("size", "51").andExpect(status().isBadRequest());
        search("cursor", "abc").andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("postingId 로 거르고, applicationId 로 거르면 담기 전에 한 분석도 나온다")
    void filters() throws Exception {
        Long postingId = posting("토스", "Server Developer");
        Long otherPostingId = posting("당근", "Backend Developer");
        Long beforeSaving = done(userId, postingId, null);
        Long applicationId = fixture.addApplication(userId, postingId);
        Long afterSaving = done(userId, postingId, applicationId);
        Long other = done(userId, otherPostingId, null);

        search("postingId", otherPostingId.toString())
                .andExpect(jsonPath("$.data.items[*].id", Matchers.contains(other.intValue())));
        search("applicationId", applicationId.toString())
                .andExpect(jsonPath(
                        "$.data.items[*].id", Matchers.contains(afterSaving.intValue(), beforeSaving.intValue())));
        search("applicationId", applicationId.toString(), "postingId", otherPostingId.toString())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    @DisplayName("남의 지원이나 없는 지원의 id 로 목록을 부르면 404 다")
    void othersApplication() throws Exception {
        Long otherId = fixture.createUser();
        Long postingId = posting("토스", "Server Developer");
        Long othersApplicationId = fixture.addApplication(otherId, postingId);
        done(userId, postingId, null);

        search("applicationId", othersApplicationId.toString()).andExpect(status().isNotFound());
        search("applicationId", String.valueOf(Long.MAX_VALUE)).andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("로그인하지 않으면 401 이다")
    void loginRequired() throws Exception {
        mockMvc.perform(get("/api/v1/analyses")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/analyses/1")).andExpect(status().isUnauthorized());
    }

    private ResultActions search(String... params) throws Exception {
        MockHttpServletRequestBuilder request = get("/api/v1/analyses");
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return perform(request);
    }

    private ResultActions open(Long analysisId) throws Exception {
        return perform(get("/api/v1/analyses/{analysisId}", analysisId));
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        LoginUser loginUser = new LoginUser(userId);
        return mockMvc.perform(
                request.with(authentication(new UsernamePasswordAuthenticationToken(loginUser, null, List.of()))));
    }

    private Long posting(String company, String title) {
        return fixture.addPosting(null, company, title);
    }

    private Long done(Long owner, Long postingId, Long applicationId) {
        return fixture.insert(
                "insert into tailored_analyses (user_id, posting_id, application_id, bundle_key, status,"
                        + " required_match_rate, verdict, created_at)"
                        + " values (?, ?, ?, ?, 'DONE', 75.0, 'GOOD', '2026-12-21 10:00:00')",
                owner,
                postingId,
                applicationId,
                "0".repeat(64));
    }

    private Long unavailable(Long postingId, String reason) {
        return fixture.insert(
                "insert into tailored_analyses (user_id, posting_id, bundle_key, status, unavailable_reason)"
                        + " values (?, ?, ?, 'UNAVAILABLE', ?)",
                userId,
                postingId,
                "0".repeat(64),
                reason);
    }

    private Long requirement(Long postingId, String kind, String content) {
        return fixture.insert(
                "insert into posting_requirements (posting_id, kind, content) values (?, ?, ?)",
                postingId,
                kind,
                content);
    }

    private void item(
            Long analysisId, Long requirementId, String kind, String quote, String suggestion, String suggestDocType) {
        fixture.insert(
                "insert into tailored_analysis_items (analysis_id, requirement_id, requirement_kind, result,"
                        + " posting_quote, suggestion, suggest_doc_type) values (?, ?, ?, 'NOT_FOUND', ?, ?, ?)",
                analysisId,
                requirementId,
                kind,
                quote,
                suggestion,
                suggestDocType);
    }

    private void document(Long analysisId, String docType, Long fileId, String label) {
        jdbc.update(
                "insert into tailored_analysis_documents (analysis_id, doc_type, stored_file_id, version_label)"
                        + " values (?, ?, ?, ?)",
                analysisId,
                docType,
                fileId,
                label);
    }
}
