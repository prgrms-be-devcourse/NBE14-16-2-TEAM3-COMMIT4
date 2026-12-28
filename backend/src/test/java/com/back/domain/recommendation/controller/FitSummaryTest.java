package com.back.domain.recommendation.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.recommendation.service.RecommendationService;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.back.support.RecommendationFixture;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
@AutoConfigureMockMvc
class FitSummaryTest {

    @Autowired
    private RecommendationService service;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    private RecommendationFixture fixture;
    private long userId;
    private long postingId;

    @BeforeEach
    void setUp() {
        fixture = new RecommendationFixture(jdbc);
        userId = filledUser("Java");
        fixture.base(userId, "RESUME");
        postingId = fixture.posting();
    }

    @AfterEach
    void cleanUp() {
        fixture.cleanUp();
    }

    /** 직무, 연차(3년), 기술을 다 채운 회원. */
    private long filledUser(String... skills) {
        long id = fixture.user();
        fixture.profile(id, 3, skills);
        jdbc.update("insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')", id);
        return id;
    }

    private ResultActions call(long user, long posting) throws Exception {
        return mockMvc.perform(get("/api/v1/postings/{id}/fit-summary", posting)
                .with(authentication(new UsernamePasswordAuthenticationToken(new LoginUser(user), null, List.of()))));
    }

    private static DocumentContext body(ResultActions result) throws Exception {
        return JsonPath.parse(result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private DocumentContext summary(long user, long posting) throws Exception {
        return body(call(user, posting).andExpect(status().isOk()));
    }

    private DocumentContext calculated() throws Exception {
        service.calculate(userId, postingId);
        return summary(userId, postingId);
    }

    private void rejected(long user, long posting, int status, String code) throws Exception {
        call(user, posting)
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.error.code").value(code));
    }

    private void set(long requirement, String column, Object value) {
        jdbc.update("update posting_requirements set " + column + " = ? where id = ?", value, requirement);
    }

    private void postingSet(String column, Object value) {
        jdbc.update("update job_postings set " + column + " = ? where id = ?", value, postingId);
    }

    private long talent(String tag) {
        long id = fixture.requirement(postingId, "TALENT");
        jdbc.update(
                "update posting_requirements set talent_tag_id = (select id from talent_tags where name = ?)"
                        + " where id = ?",
                tag,
                id);
        return id;
    }

    private void talentOf(long review, String tag) {
        jdbc.update(
                "insert into normalized_document_talent_tags (normalized_document_id, talent_tag_id, origin)"
                        + " select ?, id, 'USER' from talent_tags where name = ?",
                review,
                tag);
    }

    private static Map<String, Object> item(DocumentContext body, long requirement) {
        return body.<List<Map<String, Object>>>read("$.data.required.items[?(@.requirementId == " + requirement + ")]")
                .getFirst();
    }

    private static String checks(DocumentContext body, long requirement) {
        Map<?, ?> checks = (Map<?, ?>) item(body, requirement).get("checks");
        return checks.get("skills") + "|" + checks.get("careerYears") + "|" + checks.get("education");
    }

    @Test
    @DisplayName("필수 요건의 맞는 항목과 없는 항목, 기준 없는 요건을 나눠 주고 점수 숫자는 주지 않는다")
    void required() throws Exception {
        long java = fixture.requirement(postingId, "REQUIRED", "Java");
        long aws = fixture.requirement(postingId, "REQUIRED", "AWS");
        long free = fixture.requirement(postingId, "REQUIRED");

        DocumentContext body = calculated();

        assertThat(body.<Boolean>read("$.data.isRecommended")).isFalse();
        assertThat(body.<String>read("$.data.reason")).isEqualTo("필수 요건 2개 중 1개가 맞아요.");
        assertThat(body.<String>read("$.data.fitLevel")).isEqualTo("LOW");
        assertThat(body.<Integer>read("$.data.required.matchedCount")).isEqualTo(1);
        assertThat(body.<Integer>read("$.data.required.totalCount")).isEqualTo(2);
        assertThat(item(body, java)).containsEntry("matched", true).containsEntry("foundIn", null);
        assertThat(item(body, aws)).containsEntry("matched", false).containsEntry("foundIn", null);
        assertThat(body.<List<Map<String, Object>>>read("$.data.required.uncountedItems"))
                .containsExactly(Map.of("requirementId", (int) free, "content", "요건"));
        assertThat(body.<String>read("$.data.calculatedAt")).isNotNull();
        assertThat(body.<Map<String, Object>>read("$.data"))
                .containsOnlyKeys(
                        "isRecommended", "reason", "fitLevel", "required", "preferred", "talent", "calculatedAt");
    }

    @Test
    @DisplayName("맞는 항목마다 찾은 베이스 문서를 주고, 프로필에서만 맞으면 null 이다")
    void foundIn() throws Exception {
        jdbc.update("delete from base_documents where user_id = ?", userId);
        fixture.base(userId, "RESUME", "AWS");
        fixture.base(userId, "PORTFOLIO", "Docker");
        fixture.base(userId, "COVER_LETTER", "Python");
        long profile = fixture.requirement(postingId, "REQUIRED", "Java");
        long resume = fixture.requirement(postingId, "REQUIRED", "AWS");
        long portfolio = fixture.requirement(postingId, "REQUIRED", "Docker");
        long coverLetter = fixture.requirement(postingId, "REQUIRED", "Python");

        DocumentContext body = calculated();

        assertThat(body.<Boolean>read("$.data.isRecommended")).isTrue();
        assertThat(item(body, profile)).containsEntry("matched", true).containsEntry("foundIn", null);
        assertThat(item(body, resume)).containsEntry("foundIn", "RESUME");
        assertThat(item(body, portfolio)).containsEntry("foundIn", "PORTFOLIO");
        assertThat(item(body, coverLetter)).containsEntry("foundIn", "COVER_LETTER");
    }

    @Test
    @DisplayName("기준마다 충족했는지 주고 없는 기준은 null 이다. 하나라도 틀리면 맞지 않는다. 저장된 결과와 같다")
    void checks() throws Exception {
        long any = fixture.requirement(postingId, "REQUIRED", "Java", "AWS");
        long all = fixture.requirement(postingId, "REQUIRED", "Java", "AWS");
        set(all, "match_mode", "ALL");
        long tooSenior = fixture.requirement(postingId, "REQUIRED", "Java");
        set(tooSenior, "min_career_years", 5);
        long years = fixture.requirement(postingId, "REQUIRED");
        set(years, "min_career_years", 3);
        long education = fixture.requirement(postingId, "REQUIRED");
        set(education, "min_education", "BACHELOR");

        DocumentContext body = calculated();

        assertThat(checks(body, any)).isEqualTo("true|null|null");
        assertThat(checks(body, all)).isEqualTo("false|null|null");
        assertThat(checks(body, tooSenior)).isEqualTo("true|false|null");
        assertThat(checks(body, years)).isEqualTo("null|true|null");
        assertThat(checks(body, education)).isEqualTo("null|null|false");
        assertThat(fixture.matches(userId, postingId))
                .containsExactly(any + "|1|-", all + "|0|-", tooSenior + "|0|-", years + "|1|-", education + "|0|-");
        for (long id : List.of(any, all, tooSenior, years, education)) {
            assertThat(item(body, id))
                    .containsEntry("matched", !checks(body, id).contains("false"));
        }
    }

    @Test
    @DisplayName("우대사항과 인재상은 맞는 것만 준다. 같은 꼬리표는 한 번만 준다")
    void preferredAndTalent() throws Exception {
        long portfolio = fixture.base(userId, "PORTFOLIO", "Docker");
        talentOf(portfolio, "협업");
        fixture.requirement(postingId, "REQUIRED", "Java");
        fixture.requirement(postingId, "REQUIRED", "Java");
        long docker = fixture.requirement(postingId, "PREFERRED", "Docker");
        fixture.requirement(postingId, "PREFERRED", "AWS");
        fixture.requirement(postingId, "PREFERRED");
        talent("협업");
        talent("협업");
        talent("주도성");

        DocumentContext body = calculated();

        assertThat(body.<List<Map<String, Object>>>read("$.data.preferred.matchedItems"))
                .containsExactly(Map.of("requirementId", (int) docker, "content", "요건", "foundIn", "PORTFOLIO"));
        assertThat(body.<List<String>>read("$.data.talent.matchedTags[*].name")).containsExactly("협업");
        assertThat(body.<List<String>>read("$.data.talent.matchedTags[*].foundIn"))
                .containsExactly("PORTFOLIO");
        assertThat(body.<List<Object>>read("$.data.required.uncountedItems")).isEmpty();
    }

    /** 필수 요건 두 줄이 다 맞는 공고. 회원은 직무 BACKEND 를 골랐다. */
    private void allRequiredMatched() {
        fixture.requirement(postingId, "REQUIRED", "Java");
        fixture.requirement(postingId, "REQUIRED", "Java");
    }

    private void differentRegion() {
        List<Long> regions = jdbc.queryForList("select id from regions order by id limit 2", Long.class);
        postingSet("region_id", regions.get(0));
        jdbc.update("insert into career_profile_regions (user_id, region_id) values (?, ?)", userId, regions.get(1));
    }

    private void differentCompanySize() {
        jdbc.update(
                "update companies set company_size = 'LARGE'"
                        + " where id = (select company_id from job_postings where id = ?)",
                postingId);
        jdbc.update("insert into career_profile_company_sizes (user_id, company_size) values (?, 'MID')", userId);
    }

    private void assertReason(boolean recommended, String reason) throws Exception {
        DocumentContext body = calculated();
        assertThat(body.<Boolean>read("$.data.isRecommended")).isEqualTo(recommended);
        assertThat(body.<String>read("$.data.reason")).isEqualTo(reason);
    }

    @Test
    @DisplayName("필수가 다 맞는데 직무가 달라 추천이 아니면 이유에 적는다")
    void reasonJobCategory() throws Exception {
        allRequiredMatched();
        postingSet("job_category", "FRONTEND");
        assertReason(false, "필수 요건 2개 중 2개가 맞아요. 다만 희망 조건(직무)과 달라요.");
    }

    @Test
    @DisplayName("필수가 다 맞는데 지역이 달라 추천이 아니면 이유에 적는다")
    void reasonRegion() throws Exception {
        allRequiredMatched();
        differentRegion();
        assertReason(false, "필수 요건 2개 중 2개가 맞아요. 다만 희망 조건(지역)과 달라요.");
    }

    @Test
    @DisplayName("필수가 다 맞는데 회사 크기가 달라 추천이 아니면 이유에 적는다")
    void reasonCompanySize() throws Exception {
        allRequiredMatched();
        differentCompanySize();
        assertReason(false, "필수 요건 2개 중 2개가 맞아요. 다만 희망 조건(회사 크기)과 달라요.");
    }

    @Test
    @DisplayName("필수가 다 맞는데 닫혔거나 마감일이 지났거나 원문이 내려가 추천이 아니면 마감했다고 적는다")
    void reasonClosed() throws Exception {
        String reason = "필수 요건 2개 중 2개가 맞아요. 다만 마감한 공고예요.";
        allRequiredMatched();
        postingSet("status", "CLOSED");
        assertReason(false, reason);
        postingSet("source_removed_at", "2026-12-20 04:00:00");
        assertReason(false, reason);
        postingSet("source_removed_at", null);
        postingSet("status", "OPEN");
        postingSet("deadline", "2026-12-01");
        assertReason(false, reason);
    }

    @Test
    @DisplayName("까닭이 여럿이면 한 줄에 함께 적는다")
    void reasonsTogether() throws Exception {
        allRequiredMatched();
        postingSet("job_category", "FRONTEND");
        differentRegion();
        differentCompanySize();
        assertReason(false, "필수 요건 2개 중 2개가 맞아요. 다만 희망 조건(직무, 지역, 회사 크기)과 달라요.");
        postingSet("status", "CLOSED");
        assertReason(false, "필수 요건 2개 중 2개가 맞아요. 다만 마감한 공고이고 희망 조건(직무, 지역, 회사 크기)과 달라요.");
    }

    @Test
    @DisplayName("추천이거나 필수가 덜 맞으면 까닭을 붙이지 않는다. 우대와 인재상이 다 틀려도 필수가 다 맞으면 추천이다")
    void noExtraReason() throws Exception {
        allRequiredMatched();
        fixture.requirement(postingId, "PREFERRED", "AWS");
        talent("협업");
        assertReason(true, "필수 요건 2개 중 2개가 맞아요.");

        fixture.requirement(postingId, "REQUIRED", "AWS");
        postingSet("job_category", "FRONTEND");
        assertReason(false, "필수 요건 3개 중 2개가 맞아요.");
    }

    @Test
    @DisplayName("커리어 정보가 없거나 덜 채웠으면 409 CAREER_PROFILE_REQUIRED")
    void needsCareerProfile() throws Exception {
        rejected(fixture.user(), postingId, 409, "CAREER_PROFILE_REQUIRED");
        jdbc.update("delete from career_profile_job_categories where user_id = ?", userId);
        rejected(userId, postingId, 409, "CAREER_PROFILE_REQUIRED");
    }

    @Test
    @DisplayName("베이스 이력서가 없으면 409 BASE_RESUME_REQUIRED")
    void needsBaseResume() throws Exception {
        long other = filledUser("Java");
        fixture.base(other, "PORTFOLIO");
        rejected(other, postingId, 409, "BASE_RESUME_REQUIRED");
        // 회원이 고칠 수 있는 것을 공고 상태보다 먼저 알린다
        postingSet("requirement_status", "PENDING");
        rejected(other, postingId, 409, "BASE_RESUME_REQUIRED");
    }

    @Test
    @DisplayName("요건 정리 전이면 REQUIREMENTS_NOT_READY, 실패했으면 REQUIREMENTS_FAILED")
    void requirementStatus() throws Exception {
        postingSet("requirement_status", "PENDING");
        rejected(userId, postingId, 409, "REQUIREMENTS_NOT_READY");
        postingSet("requirement_status", "FAILED");
        rejected(userId, postingId, 409, "REQUIREMENTS_FAILED");
    }

    private void calculatingThenShown() throws Exception {
        call(userId, postingId)
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.data.status").value("CALCULATING"));
        await().atMost(Duration.ofSeconds(10))
                .untilAsserted(() -> call(userId, postingId).andExpect(status().isOk()));
    }

    @Test
    @DisplayName("점수가 없으면 202 를 주고 계산을 시작해 다음에는 나온다. 마감 공고도 된다")
    void calculating() throws Exception {
        fixture.requirement(postingId, "REQUIRED", "Java");
        fixture.requirement(postingId, "REQUIRED", "Java");
        postingSet("status", "CLOSED");

        calculatingThenShown();

        DocumentContext body = summary(userId, postingId);
        assertThat(body.<String>read("$.data.fitLevel")).isEqualTo("HIGH");
        // 공고 상세의 추천 표시처럼 마감한 공고는 추천이 아니다
        assertThat(body.<Boolean>read("$.data.isRecommended")).isFalse();
    }

    @Test
    @DisplayName("저장한 뒤에 회원 정보가 바뀌어 어긋나면 섞어 보여 주지 않고 다시 계산한다")
    void staleScore() throws Exception {
        long java = fixture.requirement(postingId, "REQUIRED", "Java");
        fixture.requirement(postingId, "REQUIRED", "AWS");
        assertThat(item(calculated(), java)).containsEntry("matched", true);

        // 총점은 그대로고 맞는 요건만 서로 바뀐다
        jdbc.update(
                "update career_profile_skills set skill_id = (select id from skills where name = 'AWS')"
                        + " where user_id = ?",
                userId);
        calculatingThenShown();
        assertThat(item(summary(userId, postingId), java)).containsEntry("matched", false);

        // 점수와 요건은 그대로고 추천 조건만 바뀐다
        postingSet("job_category", "FRONTEND");
        jdbc.update("update recommendation_scores set is_recommended = true where user_id = ?", userId);
        calculatingThenShown();
        assertThat(summary(userId, postingId).<Boolean>read("$.data.isRecommended"))
                .isFalse();
    }

    @Test
    @DisplayName("저장된 총점만 지금 계산과 달라도 옛 맞는 정도를 주지 않고 다시 계산한다")
    void staleTotalScore() throws Exception {
        fixture.requirement(postingId, "REQUIRED", "Java");
        fixture.requirement(postingId, "REQUIRED", "AWS");
        calculated();
        jdbc.update("update recommendation_scores set total_score = 90 where user_id = ?", userId);

        calculatingThenShown();

        assertThat(summary(userId, postingId).<String>read("$.data.fitLevel")).isEqualTo("LOW");
    }

    @Test
    @DisplayName("비교할 필수 요건이 모자라 점수가 없는 공고는 기다리게 하지 않고 비교한 것까지 준다")
    void notEnoughRequirements() throws Exception {
        long java = fixture.requirement(postingId, "REQUIRED", "Java");

        DocumentContext body = summary(userId, postingId);

        assertThat(item(body, java)).containsEntry("matched", true);
        assertThat(body.<Boolean>read("$.data.isRecommended")).isFalse();
        assertThat(body.<String>read("$.data.reason")).startsWith("비교할 수 있는 필수 요건이 적어서");
        assertThat(body.<Object>read("$.data.fitLevel")).isNull();
        assertThat(body.<Object>read("$.data.calculatedAt")).isNull();
    }

    @Test
    @DisplayName("같은 공고라도 회원마다 자기 결과만 본다")
    void ownResult() throws Exception {
        long line = fixture.requirement(postingId, "REQUIRED", "Java");
        fixture.requirement(postingId, "REQUIRED", "Java");
        long other = filledUser("AWS");
        fixture.base(other, "RESUME");
        service.calculate(other, postingId);

        assertThat(item(calculated(), line)).containsEntry("matched", true);
        assertThat(item(summary(other, postingId), line)).containsEntry("matched", false);
    }

    @Test
    @DisplayName("없는 공고, 남이 가져온 공고, 회사 요청으로 내린 공고는 404, 로그인하지 않으면 401")
    void notVisible() throws Exception {
        long owner = fixture.user();
        rejected(userId, fixture.posting(owner), 404, "NOT_FOUND");
        rejected(userId, Long.MAX_VALUE, 404, "NOT_FOUND");
        postingSet("source_url", "removed:" + postingId);
        rejected(userId, postingId, 404, "NOT_FOUND");
        mockMvc.perform(get("/api/v1/postings/{id}/fit-summary", postingId)).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("내린 공고를 이미 담은 회원에게는 공고 상세처럼 요건 없이 준다")
    void takenDownButSaved() throws Exception {
        postingSet("source_url", "removed:" + postingId);
        jdbc.update("insert into applications (user_id, posting_id) values (?, ?)", userId, postingId);
        try {
            DocumentContext body = summary(userId, postingId);
            assertThat(body.<Boolean>read("$.data.isRecommended")).isFalse();
            assertThat(body.<List<Object>>read("$.data.required.items")).isEmpty();
        } finally {
            jdbc.update("delete from applications where user_id = ?", userId);
        }
    }
}
