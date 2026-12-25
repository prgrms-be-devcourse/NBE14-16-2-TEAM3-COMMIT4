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
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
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
class AnalysisOptionsTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private DocumentFixture fixture;
    private Long userId;
    private Long postingId;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        userId = fixture.createUser();
        postingId = fixture.addPosting(null, "토스", "Server Developer");
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("문서가 하나도 없어도 오류 없이 빈 값이 온다")
    void noDocuments() throws Exception {
        String response = body(options()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.postingId").value(postingId)));

        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.defaults"))
                .containsOnlyKeys("RESUME", "PORTFOLIO", "COVER_LETTER")
                .containsEntry("RESUME", null)
                .containsEntry("PORTFOLIO", null)
                .containsEntry("COVER_LETTER", null);
        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.choices"))
                .containsExactlyInAnyOrderEntriesOf(
                        Map.of("RESUME", List.of(), "PORTFOLIO", List.of(), "COVER_LETTER", List.of()));
    }

    @Test
    @DisplayName("담지 않은 공고면 베이스 문서가 처음 값이고, 고를 목록은 ETC 를 뺀 내 문서의 모든 버전이다")
    void baseDocuments() throws Exception {
        Long resumeId = fixture.addDocument(userId, "RESUME", "백엔드 이력서");
        Long baseId = fixture.addVersion(resumeId, 1, null, "글");
        // 글자를 못 읽은 파일은 목록에는 있고 readable 이 false 다.
        Long latestId = fixture.addVersion(resumeId, 2, null, null);
        fixture.setBase(userId, "RESUME", baseId);
        Long newerResumeId = fixture.addDocument(userId, "RESUME", "신입 이력서");
        Long newerId = fixture.addVersion(newerResumeId, 1, null, "글");
        fixture.addVersion(fixture.addDocument(userId, "ETC", "자격증"), 1, null, "글");
        fixture.addVersion(fixture.addDocument(fixture.createUser(), "RESUME", "남의 이력서"), 1, null, "글");

        String response = body(options().andExpect(status().isOk()));

        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.defaults"))
                .containsEntry("RESUME", option("DOCUMENT_VERSION", baseId, "백엔드 이력서 v1 (베이스)"))
                .containsEntry("PORTFOLIO", null)
                .containsEntry("COVER_LETTER", null);
        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.choices"))
                .containsEntry(
                        "RESUME",
                        List.of(
                                option("DOCUMENT_VERSION", newerId, "신입 이력서 v1"),
                                unreadable("DOCUMENT_VERSION", latestId, "백엔드 이력서 v2"),
                                option("DOCUMENT_VERSION", baseId, "백엔드 이력서 v1 (베이스)")))
                .containsEntry("PORTFOLIO", List.of())
                .containsEntry("COVER_LETTER", List.of());
    }

    @Test
    @DisplayName("지원에 붙인 문서가 베이스보다 먼저 처음 값이고, 붙이지 않은 종류는 베이스다")
    void attachedDocuments() throws Exception {
        Long baseResumeId = version("RESUME", "베이스 이력서");
        Long attachedResumeId = version("RESUME", "토스용 이력서");
        Long basePortfolioId = version("PORTFOLIO", "포트폴리오");
        fixture.setBase(userId, "RESUME", baseResumeId);
        fixture.setBase(userId, "PORTFOLIO", basePortfolioId);
        Long applicationId = fixture.addApplication(userId, postingId);
        fixture.attach(applicationId, "RESUME", attachedResumeId);

        String response =
                body(options("applicationId", applicationId.toString()).andExpect(status().isOk()));

        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.defaults"))
                .containsEntry("RESUME", option("DOCUMENT_VERSION", attachedResumeId, "토스용 이력서 v1"))
                .containsEntry("PORTFOLIO", option("DOCUMENT_VERSION", basePortfolioId, "포트폴리오 v1 (베이스)"))
                .containsEntry("COVER_LETTER", null);
    }

    @Test
    @DisplayName("공고 안 새 버전이 있으면 최신 것이 처음 값이다. applicationId 를 안 줘도 담은 공고면 같다")
    void applicationVersions() throws Exception {
        Long sourceId = version("RESUME", "백엔드 이력서");
        Long applicationId = fixture.addApplication(userId, postingId);
        Long slotId = fixture.attach(applicationId, "RESUME", sourceId);
        Long second = fixture.addApplicationVersion(slotId, 2, readableFile());
        Long third = fixture.addApplicationVersion(slotId, 3, readableFile());
        Map<String, Object> latest = option("APPLICATION_VERSION", third, "백엔드 이력서 v1에서 시작, 공고 안 v3");

        for (ResultActions result : List.of(options("applicationId", applicationId.toString()), options())) {
            String response = body(result.andExpect(status().isOk()));

            assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.defaults"))
                    .containsEntry("RESUME", latest);
            assertThat(JsonPath.<List<Object>>read(response, "$.data.choices.RESUME"))
                    .containsExactly(
                            latest,
                            option("APPLICATION_VERSION", second, "백엔드 이력서 v1에서 시작, 공고 안 v2"),
                            option("DOCUMENT_VERSION", sourceId, "백엔드 이력서 v1"));
        }
    }

    @Test
    @DisplayName("남의 지원, 없는 지원, 다른 공고의 지원 id 는 404 다")
    void othersApplication() throws Exception {
        Long othersApplicationId = fixture.addApplication(fixture.createUser(), postingId);
        Long otherPostingId = fixture.addPosting(null, "당근", "Backend Developer");
        Long otherPostingApplicationId = fixture.addApplication(userId, otherPostingId);

        for (Long applicationId : List.of(othersApplicationId, Long.MAX_VALUE, otherPostingApplicationId)) {
            options("applicationId", applicationId.toString())
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        }
    }

    @Test
    @DisplayName("없는 공고와 남이 가져온 공고는 404 다")
    void invisiblePosting() throws Exception {
        Long othersPostingId = fixture.addPosting(fixture.createUser(), "비공개", "남이 가져온 공고");

        for (Long id : List.of(othersPostingId, Long.MAX_VALUE)) {
            perform(get("/api/v1/analyses/options").param("postingId", id.toString()))
                    .andExpect(status().isNotFound());
        }
    }

    @Test
    @DisplayName("오늘 남은 분석 횟수와 외부 AI 동의가 필요한지를 함께 준다")
    void usageAndConsent() throws Exception {
        options()
                .andExpect(jsonPath("$.data.usage.usageType").value("ANALYSIS"))
                .andExpect(jsonPath("$.data.usage.limit").value(5))
                .andExpect(jsonPath("$.data.usage.used").value(0))
                .andExpect(jsonPath("$.data.usage.remaining").value(5))
                .andExpect(jsonPath("$.data.usage.resetAt").isNotEmpty())
                .andExpect(jsonPath("$.data.aiConsentRequired").value(true));

        jdbc.update("update users set ai_consent_at = now() where id = ?", userId);
        fixture.insert(
                "insert into ai_call_logs (user_id, call_type, result, counted, started_at, finished_at)"
                        + " values (?, 'ANALYSIS', 'SUCCESS', true, ?, ?)",
                userId,
                LocalDateTime.now(),
                LocalDateTime.now());

        options()
                .andExpect(jsonPath("$.data.usage.used").value(1))
                .andExpect(jsonPath("$.data.usage.remaining").value(4))
                .andExpect(jsonPath("$.data.aiConsentRequired").value(false));
        jdbc.update("delete from ai_call_logs where user_id = ?", userId);
    }

    @Test
    @DisplayName("요건이 아직 정리되지 않은 공고면 창을 열 때 409 다. 정리에 실패한 공고는 열리고, 남의 지원 id 는 그대로 404 다")
    void requirementsNotReady() throws Exception {
        Long othersApplicationId = fixture.addApplication(fixture.createUser(), postingId);
        jdbc.update("update job_postings set requirement_status = 'PENDING' where id = ?", postingId);

        options()
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REQUIREMENTS_NOT_READY"));
        options("applicationId", othersApplicationId.toString()).andExpect(status().isNotFound());

        jdbc.update("update job_postings set requirement_status = 'FAILED' where id = ?", postingId);

        options().andExpect(status().isOk());
    }

    @Test
    @DisplayName("글자를 못 읽은 파일은 처음 값으로 넣지 않는다. 다른 버전이나 베이스로 바꿔 넣지도 않는다")
    void unreadableDefaults() throws Exception {
        Long basePortfolioId = fixture.addVersion(fixture.addDocument(userId, "PORTFOLIO", "포트폴리오"), 1, null, null);
        fixture.setBase(userId, "PORTFOLIO", basePortfolioId);
        fixture.setBase(userId, "RESUME", version("RESUME", "베이스 이력서"));
        Long sourceId = version("RESUME", "토스용 이력서");
        Long applicationId = fixture.addApplication(userId, postingId);
        Long slotId = fixture.attach(applicationId, "RESUME", sourceId);
        Long unreadableId = fixture.addApplicationVersion(slotId, 2, fixture.addFile(userId));

        String response = body(options().andExpect(status().isOk()));

        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data.defaults"))
                .containsEntry("RESUME", null)
                .containsEntry("PORTFOLIO", null);
        assertThat(JsonPath.<List<Object>>read(response, "$.data.choices.RESUME"))
                .contains(unreadable("APPLICATION_VERSION", unreadableId, "토스용 이력서 v1에서 시작, 공고 안 v2"));
        assertThat(JsonPath.<List<Object>>read(response, "$.data.choices.PORTFOLIO"))
                .containsExactly(unreadable("DOCUMENT_VERSION", basePortfolioId, "포트폴리오 v1 (베이스)"));
    }

    private Long readableFile() {
        Long fileId = fixture.addFile(userId);
        jdbc.update("update stored_files set extract_status = 'SUCCESS', extracted_text = '글' where id = ?", fileId);
        return fileId;
    }

    private Long version(String docType, String name) {
        return fixture.addVersion(fixture.addDocument(userId, docType, name), 1, null, "글");
    }

    private static Map<String, Object> option(String source, Long versionId, String label) {
        return option(source, versionId, label, true);
    }

    private static Map<String, Object> unreadable(String source, Long versionId, String label) {
        return option(source, versionId, label, false);
    }

    private static Map<String, Object> option(String source, Long versionId, String label, boolean readable) {
        return Map.of("source", source, "versionId", versionId.intValue(), "label", label, "readable", readable);
    }

    private ResultActions options(String... params) throws Exception {
        MockHttpServletRequestBuilder request =
                get("/api/v1/analyses/options").param("postingId", postingId.toString());
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
        }
        return perform(request);
    }

    private ResultActions perform(MockHttpServletRequestBuilder request) throws Exception {
        LoginUser loginUser = new LoginUser(userId);
        return mockMvc.perform(
                request.with(authentication(new UsernamePasswordAuthenticationToken(loginUser, null, List.of()))));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
