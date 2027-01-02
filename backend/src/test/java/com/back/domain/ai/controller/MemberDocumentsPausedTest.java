package com.back.domain.ai.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.ai.client.AiClient;
import com.back.domain.ai.client.AiReply;
import com.back.domain.document.support.DocumentFixture;
import com.back.domain.document.support.TestFiles;
import com.back.domain.posting.requirement.RequirementOrganizer;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.back.support.RequirementFixture;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import java.nio.charset.StandardCharsets;
import java.util.List;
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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

/** 회원 문서를 AI 로 보내지 않게 막은 서버 (CM4-130). */
@IntegrationTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "app.ai.member-documents-enabled=false")
class MemberDocumentsPausedTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RequirementOrganizer organizer;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private TransactionTemplate transaction;

    @MockitoBean
    private AiClient aiClient;

    private DocumentFixture fixture;
    private Long userId;
    private Long versionId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        jdbc.update("update users set ai_consent_at = now(6) where id = ?", userId);
        versionId = fixture.addVersion(fixture.addDocument(userId, "RESUME", "이력서"), 1, null, "이력서 본문");
    }

    @AfterEach
    void tearDown() throws Exception {
        jdbc.update("delete from ai_call_logs where user_id = ?", userId);
        fixture.clean();
    }

    @ParameterizedTest(name = "forceNew={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("맞춤 분석과 다시 분석을 요청하면 409 로 까닭을 주고, AI 를 부르지 않고 횟수도 쓰지 않는다")
    void analysisIsPaused(boolean forceNew) throws Exception {
        Long postingId = fixture.addPosting(null, "시험회사", "서버 개발자");
        jdbc.update("update job_postings set content_hash = ? where id = ?", "a".repeat(64), postingId);
        fixture.insert(
                "insert into posting_requirements (posting_id, kind, content, sort_order) values (?, 'REQUIRED', ?, 0)",
                postingId,
                "Java 3년 이상");

        expectPaused(perform(
                post("/api/v1/analyses").contentType(MediaType.APPLICATION_JSON).content("""
                        {"postingId": %d, "forceNew": %s,
                         "documents": {"RESUME": {"source": "DOCUMENT_VERSION", "versionId": %d}}}
                        """.formatted(
                                postingId, forceNew, versionId))));
    }

    @Test
    @DisplayName("문서 검토를 요청하면 첫 베이스가 될 검토도 409 로 막는다")
    void reviewIsPaused() throws Exception {
        expectPaused(perform(post("/api/v1/document-versions/{id}/reviews", versionId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"method\": \"AI\"}")));
    }

    @Test
    @DisplayName("동의 전이어도 동의를 묻지 않고 멈췄다고 알린다")
    void pausedBeforeConsent() throws Exception {
        jdbc.update("update users set ai_consent_at = null where id = ?", userId);

        expectPaused(perform(post("/api/v1/document-versions/{id}/reviews", versionId)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"method\": \"AI\"}")));
    }

    @Test
    @DisplayName("막은 동안에도 직접 골라서 베이스를 정할 수 있다")
    void manualReviewStillWorks() throws Exception {
        perform(post("/api/v1/document-versions/{id}/reviews", versionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"method": "MANUAL", "jobCategories": [], "careerYears": null, "education": null,
                                 "regionIds": [], "experiences": [], "skills": [], "talentTagIds": []}
                                """))
                .andExpect(status().isCreated());
        perform(put("/api/v1/base-documents/RESUME")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"documentVersionId\": %d}".formatted(versionId)))
                .andExpect(status().is2xxSuccessful());

        assertThat(jdbc.queryForObject("select count(*) from base_documents where user_id = ?", Integer.class, userId))
                .isOne();
        expectNothingSent();
    }

    @Test
    @DisplayName("막은 동안에는 분석 창이 동의를 먼저 묻지 않게 알린다")
    void analysisOptionsDoNotAskConsent() throws Exception {
        jdbc.update("update users set ai_consent_at = null where id = ?", userId);
        Long postingId = fixture.addPosting(null, "시험회사", "서버 개발자");
        jdbc.update("update job_postings set requirement_status = 'DONE' where id = ?", postingId);

        perform(get("/api/v1/analyses/options").param("postingId", postingId.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.aiConsentRequired").value(false));
    }

    @Test
    @DisplayName("첫 문서를 올리면 올리기는 성공하고 자동 검토만 하지 않는다")
    void uploadSucceedsWithoutReview() throws Exception {
        perform(multipart("/api/v1/documents")
                        .file(new MockMultipartFile("file", "file.pdf", null, TestFiles.pdf()))
                        .param("docType", "PORTFOLIO")
                        .param("name", "올린 문서"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.reviewStatus").value((Object) null));

        expectNothingSent();
    }

    @Test
    @DisplayName("공고 안 버전을 베이스에 반영하면 버전은 더하고, 검토를 하지 않은 까닭을 준다")
    void applyToBaseGivesReason() throws Exception {
        Long applicationId = fixture.addApplication(userId, "시험회사", "서버 개발자", "PREPARING");
        fixture.attach(applicationId, "RESUME", versionId);
        jdbc.update("update documents set last_version_no = 1 where user_id = ?", userId);
        String added = perform(multipart("/api/v1/applications/{id}/documents/RESUME/versions", applicationId)
                        .file(new MockMultipartFile("file", "resume.pdf", null, TestFiles.pdf())))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);

        perform(post(
                        "/api/v1/application-document-versions/{id}/apply-to-base",
                        JsonPath.<Integer>read(added, "$.data.id")))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value((Object) null))
                .andExpect(jsonPath("$.data.reviewSkippedReason").value("AI_FEATURE_PAUSED"));

        expectNothingSent();
    }

    @Test
    @DisplayName("막은 동안에도 수집한 공고의 요건은 정리한다")
    void collectedPostingIsStillOrganized() {
        RequirementFixture postings = new RequirementFixture(entityManager, transaction, jdbc);
        Long postingId = postings.crawled("https://example.com/jobs/paused");
        jdbc.update("update job_postings set description = ? where id = ?", "총무를 뽑습니다. 컴퓨터활용능력이 필요합니다.", postingId);
        expectOrganized(postings, postingId);
    }

    @Test
    @DisplayName("막은 동안에도 회원이 가져온 공고의 요건은 정리한다")
    void importedPostingIsStillOrganized() {
        RequirementFixture postings = new RequirementFixture(entityManager, transaction, jdbc);
        Long postingId =
                postings.imported(postings.user(), "https://example.com/jobs/paused", "총무를 뽑습니다. 컴퓨터활용능력이 필요합니다.");
        expectOrganized(postings, postingId);
    }

    private void expectOrganized(RequirementFixture postings, Long postingId) {
        when(aiClient.isConnected()).thenReturn(true);
        when(aiClient.ask(any())).thenReturn(new AiReply("{\"requirements\": []}", "test-model", 100, 20));
        try {
            organizer.organize(postingId);

            assertThat(jdbc.queryForObject(
                            "select requirement_status from job_postings where id = ?", String.class, postingId))
                    .isEqualTo("DONE");
        } finally {
            postings.cleanUp();
        }
    }

    private void expectPaused(ResultActions result) throws Exception {
        result.andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("AI_FEATURE_PAUSED"));
        expectNothingSent();
    }

    private void expectNothingSent() {
        verify(aiClient, never()).ask(any());
        assertThat(jdbc.queryForObject("select count(*) from ai_call_logs where user_id = ?", Integer.class, userId))
                .isZero();
    }

    private ResultActions perform(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        return mockMvc.perform(request.with(
                authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()))));
    }
}
