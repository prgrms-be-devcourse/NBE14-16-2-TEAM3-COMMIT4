package com.back.domain.application.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.analysis.entity.AnalysisVerdict;
import com.back.domain.analysis.entity.TailoredAnalysis;
import com.back.domain.application.service.ApplicationCreator;
import com.back.domain.posting.entity.JobPosting;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

/** 공고 담기의 규칙. 커밋해야 확인할 수 있는 것은 ApplicationSaveCommitTest 에 있다. */
@IntegrationTest
@AutoConfigureMockMvc
@Transactional
class ApplicationControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationCreator applicationCreator;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager em;

    private Long userId;
    private Long otherUserId;
    private JobPosting posting;

    @BeforeEach
    void setUp() {
        userId = PostingFixture.insertUser(jdbc, "application@example.com");
        otherUserId = PostingFixture.insertUser(jdbc, "application-other@example.com");
        posting = PostingFixture.posting(em, "https://example.com/jobs/application-1");
    }

    @Test
    @DisplayName("이미 담은 공고를 다시 담으면 409 와 처음 지원의 id 를 주고, 아무것도 더 넣지 않는다")
    void saveTwice() throws Exception {
        save(userId, posting.getId()).andExpect(status().isCreated());
        Long applicationId = applicationId(userId, posting);

        save(userId, posting.getId())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ALREADY_SAVED"))
                .andExpect(jsonPath("$.error.details.applicationId").value(applicationId));

        assertThat(applications(userId)).isEqualTo(1);
        assertThat(histories(userId)).isEqualTo(1);
    }

    @Test
    @DisplayName("없는 공고와 남이 가져온 공고는 404 다")
    void invisiblePosting() throws Exception {
        JobPosting others = imported(otherUserId);

        save(userId, Long.MAX_VALUE)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
        save(userId, others.getId())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));

        assertThat(applications(userId)).isZero();
    }

    @Test
    @DisplayName("내가 가져온 공고는 담을 수 있다")
    void ownImportedPosting() throws Exception {
        save(userId, imported(userId).getId()).andExpect(status().isCreated());

        assertThat(applications(userId)).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 공고를 다른 사용자도 담을 수 있다")
    void twoUsers() throws Exception {
        save(userId, posting.getId()).andExpect(status().isCreated());
        save(otherUserId, posting.getId()).andExpect(status().isCreated());

        assertThat(applications(userId)).isEqualTo(1);
        assertThat(applications(otherUserId)).isEqualTo(1);
    }

    @Test
    @DisplayName("담기 전에 내가 이 공고를 분석한 결과만 새 지원에 연결한다")
    void linksEarlierAnalyses() throws Exception {
        JobPosting anotherPosting = PostingFixture.posting(em, "https://example.com/jobs/application-2");
        TailoredAnalysis mine = analysis(userId, posting);
        TailoredAnalysis others = analysis(otherUserId, posting);
        TailoredAnalysis otherPosting = analysis(userId, anotherPosting);
        em.flush();

        save(userId, posting.getId()).andExpect(status().isCreated());

        assertThat(linkedApplicationId(mine)).isEqualTo(applicationId(userId, posting));
        assertThat(linkedApplicationId(others)).isNull();
        assertThat(linkedApplicationId(otherPosting)).isNull();
    }

    @Test
    @DisplayName("postingId 가 없으면 400 이다")
    void missingPostingId() throws Exception {
        mockMvc.perform(post("/api/v1/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}")
                        .with(login(userId)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("postingId"));
    }

    @Test
    @DisplayName("로그인하지 않으면 401 이다")
    void loginRequired() throws Exception {
        mockMvc.perform(post("/api/v1/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"postingId\": %d}".formatted(posting.getId())))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
    }

    @Test
    @DisplayName("이미 담은 공고로 지원을 만들면 에러 없이 그 지원을 돌려준다 (공고 가져오기)")
    void createReturnsExisting() {
        ApplicationCreator.Result first = applicationCreator.create(userId, posting);
        ApplicationCreator.Result second = applicationCreator.create(userId, posting);

        assertThat(first.created()).isTrue();
        assertThat(second.created()).isFalse();
        assertThat(second.application().getId()).isEqualTo(first.application().getId());
        assertThat(applications(userId)).isEqualTo(1);
        assertThat(histories(userId)).isEqualTo(1);
    }

    private ResultActions save(Long userId, Long postingId) throws Exception {
        return mockMvc.perform(post("/api/v1/applications")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"postingId\": %d}".formatted(postingId))
                .with(login(userId)));
    }

    private JobPosting imported(Long ownerUserId) {
        JobPosting imported = JobPosting.importedBy(
                ownerUserId,
                PostingFixture.company(em),
                "https://example.com/jobs/imported",
                PostingFixture.content(null, null));
        em.persist(imported);
        return imported;
    }

    private TailoredAnalysis analysis(Long ownerId, JobPosting target) {
        TailoredAnalysis analysis = TailoredAnalysis.done(
                ownerId, target, null, "a".repeat(64), new BigDecimal("50.00"), AnalysisVerdict.ALMOST);
        em.persist(analysis);
        return analysis;
    }

    private Long linkedApplicationId(TailoredAnalysis analysis) {
        return jdbc.queryForObject(
                "select application_id from tailored_analyses where id = ?", Long.class, analysis.getId());
    }

    private Long applicationId(Long ownerId, JobPosting target) {
        return jdbc.queryForObject(
                "select id from applications where user_id = ? and posting_id = ?",
                Long.class,
                ownerId,
                target.getId());
    }

    private int applications(Long ownerId) {
        return jdbc.queryForObject("select count(*) from applications where user_id = ?", Integer.class, ownerId);
    }

    private int histories(Long ownerId) {
        return jdbc.queryForObject(
                "select count(*) from application_status_histories h join applications a on a.id = h.application_id"
                        + " where a.user_id = ?",
                Integer.class,
                ownerId);
    }

    /** 토큰 검사를 건너뛰고 로그인한 것으로 한다. */
    private static RequestPostProcessor login(Long userId) {
        return authentication(new UsernamePasswordAuthenticationToken(new LoginUser(userId), null, List.of()));
    }
}
