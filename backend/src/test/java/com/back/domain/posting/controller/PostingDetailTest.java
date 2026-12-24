package com.back.domain.posting.controller;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.analysis.entity.TailoredAnalysis;
import com.back.domain.application.entity.Application;
import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.JobPostingSkill;
import com.back.domain.posting.entity.MatchMode;
import com.back.domain.posting.entity.PostingContent;
import com.back.domain.posting.entity.PostingRequirement;
import com.back.domain.posting.entity.PostingRequirementSkill;
import com.back.domain.posting.entity.RequirementKind;
import com.back.domain.reference.entity.CompanySize;
import com.back.domain.reference.entity.Education;
import com.back.domain.reference.entity.JobCategory;
import com.back.domain.reference.entity.Region;
import com.back.domain.reference.entity.Skill;
import com.back.domain.reference.entity.TalentTag;
import com.back.global.security.JwtProperties;
import com.back.global.security.JwtProvider;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.transaction.annotation.Transactional;

@IntegrationTest
@AutoConfigureMockMvc
@Transactional
class PostingDetailTest {

    private static final String URL = "/api/v1/postings/{postingId}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private EntityManager em;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtProperties jwtProperties;

    private Company company;
    private int sequence;

    @BeforeEach
    void setUp() {
        company = persist(new Company("상세시험상사", null, CompanySize.STARTUP));
    }

    @Test
    @DisplayName("로그인하지 않아도 수집 공고의 상세를 본다")
    void anonymousSeesCrawled() throws Exception {
        JobPosting posting = crawled();

        detail(posting)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(posting.getId()))
                .andExpect(jsonPath("$.data.company.name").value("상세시험상사"))
                .andExpect(jsonPath("$.data.title").value("회계 담당자"))
                .andExpect(jsonPath("$.data.deadline").value("2030-01-31"))
                .andExpect(jsonPath("$.data.sourceUrl").value(posting.getSourceUrl()))
                .andExpect(jsonPath("$.data.description").value("결산을 맡아요"))
                .andExpect(jsonPath("$.data.requirementStatus").value("PENDING"))
                .andExpect(jsonPath("$.data.updatedAt").isString());
    }

    @Test
    @DisplayName("요건은 종류별로 나뉘고 sort_order 순으로 온다. 인재상에는 꼬리표가 붙는다")
    void requirementsByKindAndOrder() throws Exception {
        JobPosting posting = crawled();
        TalentTag tag = persist(new TalentTag("상세시험꼬리표"));
        requirement(posting, RequirementKind.REQUIRED, "필수 둘", null, 2);
        requirement(posting, RequirementKind.PREFERRED, "우대 하나", null, 0);
        requirement(posting, RequirementKind.TALENT, "인재상 하나", tag, 0);
        requirement(posting, RequirementKind.REQUIRED, "필수 하나", null, 1);

        detail(posting)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requirements.required[*].content", contains("필수 하나", "필수 둘")))
                .andExpect(jsonPath("$.data.requirements.preferred[*].content", contains("우대 하나")))
                .andExpect(jsonPath("$.data.requirements.talent[*].content", contains("인재상 하나")))
                .andExpect(
                        jsonPath("$.data.requirements.talent[0].talentTag.id").value(tag.getId()))
                .andExpect(
                        jsonPath("$.data.requirements.talent[0].talentTag.name").value("상세시험꼬리표"));
    }

    @Test
    @DisplayName("요건이 없는 종류는 빈 배열이다")
    void emptyRequirements() throws Exception {
        detail(crawled())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.requirements.required").isArray())
                .andExpect(jsonPath("$.data.requirements.required").isEmpty())
                .andExpect(jsonPath("$.data.requirements.preferred").isEmpty())
                .andExpect(jsonPath("$.data.requirements.talent").isEmpty());
    }

    @Test
    @DisplayName("기술, 연차, 학력 가운데 있는 것만 criteria 에 담고, 셋 다 없으면 null 이다")
    void criteria() throws Exception {
        JobPosting posting = crawled();
        PostingRequirement bySkill = persist(
                new PostingRequirement(posting, RequirementKind.REQUIRED, "기술", null, MatchMode.ANY, null, null, 0));
        Skill first = persist(new Skill("상세시험기술1"));
        Skill second = persist(new Skill("상세시험기술2"));
        persist(new PostingRequirementSkill(bySkill, second));
        persist(new PostingRequirementSkill(bySkill, first));
        persist(new PostingRequirement(posting, RequirementKind.REQUIRED, "연차", null, null, 3, null, 1));
        persist(new PostingRequirement(
                posting, RequirementKind.PREFERRED, "학력", null, null, null, Education.BACHELOR, 0));
        requirement(posting, RequirementKind.PREFERRED, "기준 없음", null, 1);

        detail(posting)
                .andExpect(status().isOk())
                .andExpect(jsonPath(
                        "$.data.requirements.required[0].criteria.skills[*].name", contains("상세시험기술1", "상세시험기술2")))
                .andExpect(jsonPath("$.data.requirements.required[0].criteria.skills[0].id")
                        .value(first.getId()))
                .andExpect(jsonPath("$.data.requirements.required[0].criteria.matchMode")
                        .value("ANY"))
                .andExpect(jsonPath("$.data.requirements.required[0].criteria.minCareerYears")
                        .value(nullValue()))
                .andExpect(jsonPath("$.data.requirements.required[1].criteria.skills")
                        .isEmpty())
                .andExpect(jsonPath("$.data.requirements.required[1].criteria.minCareerYears")
                        .value(3))
                .andExpect(jsonPath("$.data.requirements.preferred[0].criteria.minEducation")
                        .value("BACHELOR"))
                .andExpect(jsonPath("$.data.requirements.preferred[1].criteria").value(nullValue()));
    }

    @Test
    @DisplayName("없는 공고와 남이 가져온 공고는 404 이고, 가져온 사람은 본다")
    void importedOnlyForOwner() throws Exception {
        Long ownerId = PostingFixture.insertUser(jdbc, "detail-owner@example.com");
        Long otherId = PostingFixture.insertUser(jdbc, "detail-other@example.com");
        JobPosting imported = persist(JobPosting.importedBy(ownerId, company, url(), content()));

        assertNotFound(mockMvc.perform(get(URL, Long.MAX_VALUE)));
        assertNotFound(detail(imported));
        assertNotFound(mockMvc.perform(get(URL, imported.getId()).with(login(otherId))));
        mockMvc.perform(get(URL, imported.getId()).with(login(ownerId))).andExpect(status().isOk());
    }

    @Test
    @DisplayName("내린 공고는 담은 사람에게만 주고, 회사 이름, 제목, 마감일, id, 내 지원 말고는 비운다")
    void takenDownOnlyForSaver() throws Exception {
        Long saverId = PostingFixture.insertUser(jdbc, "detail-saver@example.com");
        Long otherId = PostingFixture.insertUser(jdbc, "detail-stranger@example.com");
        JobPosting posting = filledPosting();
        Application application = persist(new Application(saverId, posting));
        posting.takeDown();

        assertNotFound(detail(posting));
        assertNotFound(mockMvc.perform(get(URL, posting.getId()).with(login(otherId))));
        mockMvc.perform(get(URL, posting.getId()).with(login(saverId)))
                .andExpect(status().isOk())
                .andExpect(MockMvcResultMatchers.content()
                        .json(
                                takenDownBody(
                                        posting, "{\"id\":%d,\"status\":\"PREPARING\"}".formatted(application.getId())),
                                JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("담지 않고 맞춤 분석만 한 사람도 내린 공고의 같은 항목을 본다")
    void takenDownForAnalyzer() throws Exception {
        Long analyzerId = PostingFixture.insertUser(jdbc, "detail-analyzer@example.com");
        JobPosting posting = filledPosting();
        persist(TailoredAnalysis.unavailable(analyzerId, posting, null, "detail-bundle", "분석할 수 없어요"));
        posting.takeDown();

        mockMvc.perform(get(URL, posting.getId()).with(login(analyzerId)))
                .andExpect(status().isOk())
                .andExpect(
                        MockMvcResultMatchers.content().json(takenDownBody(posting, "null"), JsonCompareMode.STRICT));
    }

    /** 내려도 가려지는지 보려고 회사 로고, 지역, 기술, 요건까지 채운 공고. */
    private JobPosting filledPosting() {
        company = persist(new Company("상세시험내림상사", "https://example.com/logo.png", CompanySize.STARTUP));
        JobPosting posting = persist(JobPosting.crawled(
                company,
                url(),
                new PostingContent(
                        "회계 담당자",
                        JobCategory.BACKEND,
                        "경력 3년",
                        3,
                        5,
                        LocalDate.of(2030, 1, 31),
                        persist(new Region("상세시험내림지역")),
                        "결산을 맡아요",
                        null)));
        persist(new JobPostingSkill(posting, persist(new Skill("상세시험내림기술"))));
        requirement(posting, RequirementKind.REQUIRED, "남으면 안 되는 요건", null, 0);
        return posting;
    }

    private static String takenDownBody(JobPosting posting, String myApplication) {
        return """
                {"success": true, "data": {
                  "id": %d,
                  "company": {"id": null, "name": "상세시험내림상사", "logoUrl": null, "companySize": null},
                  "title": "회계 담당자",
                  "jobCategory": null, "experience": null, "minCareerYears": null, "maxCareerYears": null,
                  "region": null, "skills": [], "deadline": "2030-01-31", "status": null, "sourceType": null,
                  "isNew": false, "sourceRemoved": false, "myApplication": %s, "recommendation": null,
                  "sourceUrl": null, "description": null, "requirementStatus": null,
                  "requirements": {"required": [], "preferred": [], "talent": []},
                  "updatedAt": null
                }}
                """.formatted(posting.getId(), myApplication);
    }

    private static void assertNotFound(ResultActions result) throws Exception {
        result.andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }

    private static RequestPostProcessor login(Long userId) {
        return authentication(
                UsernamePasswordAuthenticationToken.authenticated(new LoginUser(userId), null, List.of()));
    }

    @Test
    @DisplayName("요약의 지역, 기술을 주고, 담은 사람에게는 myApplication 을 준다. 만료된 토큰은 401 TOKEN_EXPIRED 이고, 잘못된 토큰은 로그인 전처럼 본다")
    void summaryFields() throws Exception {
        Long userId = PostingFixture.insertUser(jdbc, "detail-me@example.com");
        Region region = persist(new Region("상세시험지역"));
        JobPosting posting = persist(JobPosting.crawled(
                company, url(), new PostingContent("회계 담당자", null, "경력", null, null, null, region, null, null)));
        persist(new JobPostingSkill(posting, persist(new Skill("상세시험공고기술"))));
        Application application = persist(new Application(userId, posting));

        mockMvc.perform(get(URL, posting.getId()).with(login(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.region.name").value("상세시험지역"))
                .andExpect(jsonPath("$.data.skills[*].name", contains("상세시험공고기술")))
                .andExpect(jsonPath("$.data.myApplication.id").value(application.getId()))
                .andExpect(jsonPath("$.data.myApplication.status").value("PREPARING"))
                .andExpect(jsonPath("$.data.recommendation").value(nullValue()));

        // 유효 시간이 1나노초라 만들자마자 만료된다 (만료 시각은 초 아래를 버린다).
        String expired = new JwtProvider(new JwtProperties(jwtProperties.secret(), Duration.ofNanos(1)))
                .createAccessToken(userId);
        mockMvc.perform(get(URL, posting.getId()).header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("TOKEN_EXPIRED"));
        mockMvc.perform(get(URL, posting.getId()).header(HttpHeaders.AUTHORIZATION, "Bearer broken"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.myApplication").value(nullValue()));
    }

    private PostingRequirement requirement(
            JobPosting posting, RequirementKind kind, String text, TalentTag tag, int sortOrder) {
        return persist(new PostingRequirement(posting, kind, text, tag, null, null, null, sortOrder));
    }

    private ResultActions detail(JobPosting posting) throws Exception {
        return mockMvc.perform(get(URL, posting.getId()));
    }

    private JobPosting crawled() {
        return persist(JobPosting.crawled(company, url(), content()));
    }

    private <T> T persist(T entity) {
        em.persist(entity);
        return entity;
    }

    private String url() {
        return "https://example.com/jobs/detail-" + sequence++;
    }

    private static PostingContent content() {
        return new PostingContent("회계 담당자", null, "경력", null, null, LocalDate.of(2030, 1, 31), null, "결산을 맡아요", null);
    }
}
