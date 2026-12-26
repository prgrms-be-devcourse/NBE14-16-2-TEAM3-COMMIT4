package com.back.domain.posting.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.application.entity.Application;
import com.back.domain.posting.entity.Company;
import com.back.domain.posting.entity.JobPosting;
import com.back.domain.posting.entity.JobPostingSkill;
import com.back.domain.posting.entity.PostingContent;
import com.back.domain.reference.entity.CompanySize;
import com.back.domain.reference.entity.JobCategory;
import com.back.domain.reference.entity.Region;
import com.back.domain.reference.entity.Skill;
import com.back.global.security.JwtProperties;
import com.back.global.security.JwtProvider;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.back.support.PostingFixture;
import com.back.support.RecommendationFixture;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.transaction.annotation.Transactional;

/** 다른 데이터가 있어도 통과하도록, 모든 요청을 이 테스트의 회사 이름으로 좁힌다. */
@IntegrationTest
@AutoConfigureMockMvc
@Transactional
class PostingListTest {

    private static final String COMPANY = "목록시험상사";
    private static final String URL = "/api/v1/postings";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private EntityManager em;

    @Autowired
    private JwtProperties jwtProperties;

    private Company company;
    private int sequence;

    @BeforeEach
    void setUp() {
        company = new Company(COMPANY, null, CompanySize.STARTUP);
        em.persist(company);
    }

    @Test
    @DisplayName("로그인하지 않으면 수집 공고만 보이고, 남이 가져온 공고는 목록과 totalCount 에 없다")
    void anonymousSeesOnlyCrawled() throws Exception {
        JobPosting crawled = crawled(LocalDate.now(ZoneId.systemDefault()).plusDays(1));
        imported(PostingFixture.insertUser(jdbc, "list-owner@example.com"));

        mockMvc.perform(get(URL).param("query", COMPANY))
                .andExpect(status().isOk())
                .andExpect(
                        jsonPath("$.data.items[*].id", contains(crawled.getId().intValue())))
                .andExpect(jsonPath("$.data.items[0].company.name").value(COMPANY))
                .andExpect(jsonPath("$.data.items[0].isNew").value(true))
                .andExpect(jsonPath("$.data.items[0].sourceRemoved").value(false))
                .andExpect(jsonPath("$.data.totalCount").value(1))
                .andExpect(jsonPath("$.data.hasNext").value(false));
    }

    @Test
    @DisplayName("마감 빠른 순, 상시 채용은 뒤, 같으면 id 순으로 겹치거나 빠짐 없이 이어 받는다")
    void pages() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        JobPosting open1 = crawled(null);
        JobPosting later = crawled(today.plusDays(5));
        JobPosting soon1 = crawled(today.plusDays(1));
        JobPosting open2 = crawled(null);
        JobPosting soon2 = crawled(today.plusDays(1));
        JobPosting soon3 = crawled(today.plusDays(1));
        JobPosting open3 = crawled(null);

        assertThat(readAll(2, true, 7))
                .containsExactlyElementsOf(idsOf(List.of(soon1, soon2, soon3, later, open1, open2, open3)));
        // 커서 모양은 배포 전과 같다. 마지막이 마감일 있는 공고면 "날짜_id", 상시 채용이면 "_id" 다.
        filtered("size", "1").andExpect(jsonPath("$.data.nextCursor").value(today.plusDays(1) + "_" + soon1.getId()));
        filtered("size", "5").andExpect(jsonPath("$.data.nextCursor").value("_" + open1.getId()));
    }

    @Test
    @DisplayName("hideClosed=false 는 접수 중과 마감을 넘나들며 겹치거나 빠짐 없이 이어 받는다")
    void pagesWithClosed() throws Exception {
        List<JobPosting> expected = mixedPostings();

        // 1개씩이면 모든 자리에서, 5개씩이면 접수 중의 마지막에서 한 쪽이 끝난다.
        for (int size : List.of(1, 2, 5)) {
            assertThat(readAll(size, false, expected.size())).containsExactlyElementsOf(idsOf(expected));
        }
    }

    @Test
    @DisplayName("접수 중인 공고에 원문이 내려간 시각이 남아 있어도 id 순으로 겹치거나 빠짐 없이 이어 받는다")
    void openWithRemovedAt() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        JobPosting first = crawled(today);
        JobPosting second = crawled(today);
        em.flush();
        jdbc.update("update job_postings set source_removed_at = ? where id = ?", today.atStartOfDay(), second.getId());
        em.clear();

        assertThat(readAll(1, false, 2)).containsExactlyElementsOf(idsOf(List.of(first, second)));
    }

    @Test
    @DisplayName("배포 전의 커서는 200 이고 남은 공고를 빠뜨리지 않는다")
    void oldCursorWithClosed() throws Exception {
        List<JobPosting> all = mixedPostings();
        LocalDate today = LocalDate.now(ZoneId.systemDefault());

        // 예전 순서에서 지난 마감일 공고까지 받은 화면: 접수 중 전체부터 다시 받는다.
        assertListed(
                mockMvc.perform(get(URL).param("query", COMPANY)
                        .param("hideClosed", "false")
                        .param("cursor", today.minusDays(10) + "_0")),
                all.toArray(JobPosting[]::new));
        // 예전 순서에서 상시 채용까지 받은 화면: 남은 상시 채용과 마감된 공고를 받는다.
        assertListed(
                mockMvc.perform(get(URL).param("query", COMPANY)
                        .param("hideClosed", "false")
                        .param("cursor", "_" + all.get(3).getId())),
                all.subList(4, all.size()).toArray(JobPosting[]::new));
    }

    @Test
    @DisplayName("마감 묶음의 커서를 hideClosed=true 로 보내면 빈 목록이다")
    void closedCursorWhileHiding() throws Exception {
        crawled(null);

        filtered("cursor", "c_0")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    @DisplayName("SAVED 도 접수 중이 앞이고 마감된 것과 이어 받는다")
    void savedWithClosed() throws Exception {
        Long userId = PostingFixture.insertUser(jdbc, "list-saved-closed@example.com");
        JobPosting past = crawled(LocalDate.now(ZoneId.systemDefault()).minusDays(1));
        JobPosting open = crawled(null);
        persist(new Application(userId, past));
        persist(new Application(userId, open));

        String body = mockMvc.perform(get(URL).param("query", COMPANY)
                        .param("view", "SAVED")
                        .param("hideClosed", "false")
                        .param("size", "1")
                        .with(login(userId)))
                .andExpect(jsonPath("$.data.items[*].id", contains(open.getId().intValue())))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertListed(
                mockMvc.perform(get(URL).param("query", COMPANY)
                        .param("view", "SAVED")
                        .param("hideClosed", "false")
                        .param("cursor", JsonPath.<String>read(body, "$.data.nextCursor"))
                        .with(login(userId))),
                past);
    }

    /** nextCursor 를 따라 끝까지 읽은 id. */
    private List<Integer> readAll(int size, boolean hideClosed, int total) throws Exception {
        List<Integer> ids = new ArrayList<>();
        String cursor = null;
        do {
            MockHttpServletRequestBuilder request = get(URL).param("query", COMPANY)
                    .param("size", String.valueOf(size))
                    .param("hideClosed", String.valueOf(hideClosed));
            if (cursor != null) {
                request.param("cursor", cursor);
            }
            String body = mockMvc.perform(request)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.totalCount").value(total))
                    .andReturn()
                    .getResponse()
                    .getContentAsString();
            ids.addAll(JsonPath.<List<Integer>>read(body, "$.data.items[*].id"));
            cursor = JsonPath.read(body, "$.data.nextCursor");
            assertThat(JsonPath.<Boolean>read(body, "$.data.hasNext")).isEqualTo(cursor != null);
        } while (cursor != null && ids.size() <= total);
        return ids;
    }

    private static List<Integer> idsOf(List<JobPosting> postings) {
        return postings.stream().map(posting -> posting.getId().intValue()).toList();
    }

    @Test
    @DisplayName("잘못된 커서와 범위를 벗어난 size 는 400 이다")
    void invalidPaging() throws Exception {
        for (String cursor : List.of(
                "abc",
                "2026-13-01_1",
                "2026-12-01_x",
                "_",
                "+999999999-12-31_1",
                "-999999999-01-01_1",
                "+10000-01-01_1",
                "0999-12-31_1",
                "c",
                "c2026-13-01_1",
                "c2026-12-01_x",
                "c+10000-01-01_1",
                "c0999-12-31_1")) {
            mockMvc.perform(get(URL).param("cursor", cursor))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
        }
        Long userId = PostingFixture.insertUser(jdbc, "list-cursor@example.com");
        jdbc.update("insert into career_profiles (user_id) values (?)", userId);
        mockMvc.perform(get(URL).param("view", "RECOMMENDED")
                        .param("cursor", "bad")
                        .with(login(userId)))
                .andExpect(status().isBadRequest());
        for (String size : List.of("0", "51")) {
            mockMvc.perform(get(URL).param("size", size)).andExpect(status().isBadRequest());
        }
    }

    @Test
    @DisplayName("경력 구간이 겹치면 보이고, 연차가 없는 공고는 어느 구간에서나 보인다")
    void careerRanges() throws Exception {
        JobPosting threeToFive = posting(content(null, null, 3, 5, null));
        JobPosting threeOrMore = posting(content(null, null, 3, null, null));
        JobPosting newcomer = posting(content(null, null, 0, 0, null));
        JobPosting unknown = posting(content(null, null, null, null, null));

        assertListed(filtered("careerRanges", "NEW"), newcomer, unknown);
        assertListed(filtered("careerRanges", "Y1_3"), threeToFive, threeOrMore, unknown);
        assertListed(filtered("careerRanges", "Y4_6"), threeToFive, threeOrMore, unknown);
        assertListed(filtered("careerRanges", "Y7_PLUS"), threeOrMore, unknown);
        assertListed(filtered("careerRanges", "NEW,Y7_PLUS"), threeOrMore, newcomer, unknown);
        filtered("careerRanges", "Y9").andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("같은 조건 안은 또는, 다른 조건끼리는 그리고로 지역, 기술, 직무를 거른다")
    void regionSkillCategory() throws Exception {
        Region seoul = persist(new Region("목록시험서울"));
        Region busan = persist(new Region("목록시험부산"));
        Skill excel = persist(new Skill("목록시험엑셀"));
        Skill java = persist(new Skill("목록시험자바"));
        JobPosting both = posting(content(null, JobCategory.BACKEND, null, null, seoul));
        em.persist(new JobPostingSkill(both, excel));
        em.persist(new JobPostingSkill(both, java));
        JobPosting busanJava = posting(content(null, JobCategory.DATA, null, null, busan));
        em.persist(new JobPostingSkill(busanJava, java));
        JobPosting plain = posting(content(null, null, null, null, null));

        assertListed(filtered("regionIds", seoul.getId() + "," + busan.getId()), both, busanJava);
        assertListed(filtered("skillIds", excel.getId() + "," + java.getId()), both, busanJava);
        assertListed(filtered("jobCategories", "BACKEND,DATA"), both, busanJava);
        assertListed(
                mockMvc.perform(get(URL).param("query", COMPANY)
                        .param("skillIds", java.getId().toString())
                        .param("regionIds", busan.getId().toString())),
                busanJava);
        filtered("jobCategories", "NOPE").andExpect(status().isBadRequest());

        filtered("regionIds", seoul.getId().toString())
                .andExpect(jsonPath("$.data.items[0].region.name").value("목록시험서울"))
                .andExpect(jsonPath("$.data.items[0].skills[*].name", contains("목록시험엑셀", "목록시험자바")))
                .andExpect(jsonPath("$.data.totalCount").value(1));
        assertThat(plain.getId()).isNotNull();
    }

    @Test
    @DisplayName("마감 공고는 처음에 숨기고, hideClosed=false 면 보인다. 오늘 마감은 아직 열려 있다")
    void hideClosed() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        JobPosting past = crawled(today.minusDays(1));
        JobPosting dueToday = crawled(today);
        JobPosting closed = crawled(null);
        JobPosting open = crawled(null);
        em.flush();
        jdbc.update("update job_postings set status = 'CLOSED' where id = ?", closed.getId());

        assertListed(filtered("size", "50"), dueToday, open);
        // 접수 중이 앞이다. 마감된 것 가운데 닫힌 날을 모르는 것은 뒤다.
        assertListed(filtered("hideClosed", "false"), dueToday, open, past, closed);
    }

    @Test
    @DisplayName("hideClosed=false 면 접수 중이 마감 빠른 순으로 앞, 마감된 것이 최근에 마감된 순으로 뒤다")
    void closedLast() throws Exception {
        List<JobPosting> expected = mixedPostings();

        assertListed(filtered("hideClosed", "false"), expected.toArray(JobPosting[]::new));
    }

    @Test
    @DisplayName("회사 요청으로 내린 공고는 마감 공고를 보여 달라고 해도 목록에 없다")
    void takenDownHidden() throws Exception {
        JobPosting open = crawled(null);
        em.persist(JobPosting.crawled(company, "removed:list-1", content(null)));

        assertListed(filtered("hideClosed", "false"), open);
    }

    @Test
    @DisplayName("로그인하면 내가 가져온 공고도 보이고, 담은 공고에만 myApplication 이 있다")
    void loggedIn() throws Exception {
        Long userId = PostingFixture.insertUser(jdbc, "list-me@example.com");
        Long otherUserId = PostingFixture.insertUser(jdbc, "list-other@example.com");
        JobPosting saved = crawled(LocalDate.now(ZoneId.systemDefault()));
        JobPosting mine = imported(userId);
        Application application = persist(new Application(userId, saved));
        persist(new Application(otherUserId, mine));

        assertListed(
                filtered("size", "50")
                        .andExpect(jsonPath("$.data.items[0].myApplication").value(nullValue())),
                saved);
        mockMvc.perform(get(URL).param("query", COMPANY).with(login(userId)))
                .andExpect(jsonPath("$.data.items[0].myApplication.id").value(application.getId()))
                .andExpect(jsonPath("$.data.items[0].myApplication.status").value("PREPARING"))
                .andExpect(jsonPath("$.data.items[0].recommendation").value(nullValue()))
                .andExpect(jsonPath("$.data.items[1].id").value(mine.getId()))
                .andExpect(jsonPath("$.data.items[1].myApplication").value(nullValue()));
    }

    @Test
    @DisplayName("SAVED 는 내가 담은 공고만 준다. 내린 공고도 담았으면 남는다")
    void savedView() throws Exception {
        Long userId = PostingFixture.insertUser(jdbc, "list-saved@example.com");
        JobPosting saved = crawled(null);
        crawled(null);
        JobPosting takenDown = persist(JobPosting.crawled(company, "removed:list-2", content(null)));
        persist(new Application(userId, saved));
        persist(new Application(userId, takenDown));

        assertListed(
                mockMvc.perform(get(URL).param("query", COMPANY)
                        .param("view", "SAVED")
                        .param("hideClosed", "false")
                        .with(login(userId))),
                saved,
                takenDown);
    }

    @Test
    @DisplayName("SAVED 의 내린 공고는 회사 이름, 제목, 마감일, id, 내 지원 말고는 비운다")
    void savedTakenDownFields() throws Exception {
        Long userId = PostingFixture.insertUser(jdbc, "list-saved-removed@example.com");
        Company filled = persist(new Company(COMPANY, "https://example.com/logo.png", CompanySize.STARTUP));
        JobPosting posting = persist(JobPosting.crawled(
                filled,
                url(),
                content(LocalDate.of(2030, 1, 31), JobCategory.BACKEND, 3, 5, persist(new Region("목록시험내림지역")))));
        persist(new JobPostingSkill(posting, persist(new Skill("목록시험내림기술"))));
        Application application = persist(new Application(userId, posting));
        posting.takeDown();

        mockMvc.perform(get(URL).param("query", COMPANY)
                        .param("view", "SAVED")
                        .param("hideClosed", "false")
                        .with(login(userId)))
                .andExpect(status().isOk())
                .andExpect(MockMvcResultMatchers.content()
                        .json("""
                                {"success": true, "data": {"items": [{
                                  "id": %d,
                                  "company": {"id": null, "name": "%s", "logoUrl": null, "companySize": null},
                                  "title": "회계 담당자",
                                  "jobCategory": null, "experience": null,
                                  "minCareerYears": null, "maxCareerYears": null,
                                  "region": null, "skills": [], "deadline": "2030-01-31",
                                  "status": null, "sourceType": null, "isNew": false, "sourceRemoved": false,
                                  "myApplication": {"id": %d, "status": "PREPARING"}, "recommendation": null
                                }], "nextCursor": null, "hasNext": false, "totalCount": 1}}
                                """.formatted(posting.getId(), COMPANY, application.getId()), JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("SAVED 와 RECOMMENDED 는 로그인하지 않으면 401 이다")
    void viewsNeedLogin() throws Exception {
        for (String view : List.of("SAVED", "RECOMMENDED", " SAVED")) {
            mockMvc.perform(get(URL).param("view", view))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
        }
        mockMvc.perform(get(URL).param("view", "ALL").param("view", "SAVED")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(URL).param("view", "ALL")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("RECOMMENDED 는 직무, 연차, 기술을 다 채우기 전에는 409, 채워도 점수가 없으면 빈 목록이다")
    void recommendedView() throws Exception {
        Long userId = PostingFixture.insertUser(jdbc, "list-rec@example.com");
        crawled(null);

        mockMvc.perform(get(URL).param("view", "RECOMMENDED").with(login(userId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CAREER_PROFILE_REQUIRED"));

        jdbc.update("insert into career_profiles (user_id, career_years) values (?, 3)", userId);
        jdbc.update("insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')", userId);
        mockMvc.perform(get(URL).param("view", "RECOMMENDED").with(login(userId)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CAREER_PROFILE_REQUIRED"));

        jdbc.update(
                "insert into career_profile_skills (user_id, skill_id) select ?, id from skills where name = 'Java'",
                userId);
        mockMvc.perform(get(URL).param("view", "RECOMMENDED").with(login(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty())
                .andExpect(jsonPath("$.data.totalCount").value(0))
                .andExpect(jsonPath("$.data.hasNext").value(false));
    }

    @Test
    @DisplayName("RECOMMENDED 는 내 점수 줄이 추천이고 지원할 수 있는 공고만 마감 빠른 순으로 준다")
    void recommendedOnly() throws Exception {
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        Long userId = filledUser("list-rec-only@example.com");
        JobPosting always = crawled(null);
        JobPosting later = crawled(today.plusDays(5));
        JobPosting todayDeadline = crawled(today);
        JobPosting mine = imported(userId);
        JobPosting notRecommended = crawled(today.plusDays(1));
        JobPosting unscored = crawled(today.plusDays(1));
        JobPosting noRow = crawled(today.plusDays(1));
        JobPosting others = crawled(today.plusDays(1));
        JobPosting expired = crawled(today.minusDays(1));
        JobPosting closed = crawled(today.plusDays(1));
        JobPosting removed = crawled(today.plusDays(1));
        JobPosting takenDown = persist(JobPosting.crawled(company, "removed:list-rec", content(null)));
        for (JobPosting posting : List.of(always, later, todayDeadline, mine, expired, closed, removed, takenDown)) {
            recommend(userId, posting);
        }
        score(userId, notRecommended, "55.00", false);
        score(userId, unscored, null, true);
        recommend(PostingFixture.insertUser(jdbc, "list-rec-other@example.com"), others);
        jdbc.update("update job_postings set status = 'CLOSED' where id = ?", closed.getId());
        jdbc.update("update job_postings set source_removed_at = now() where id = ?", removed.getId());
        em.clear();

        // 마감 공고 숨기기를 꺼도 지원할 수 있는 것만 추천이다.
        for (String hideClosed : List.of("true", "false")) {
            assertListed(
                    recommended(userId, "hideClosed", hideClosed)
                            .andExpect(jsonPath("$.data.totalCount").value(4)),
                    todayDeadline,
                    later,
                    always,
                    mine);
        }
    }

    @Test
    @DisplayName("RECOMMENDED 는 검색, 필터와 함께 쓰고 이어 본다")
    void recommendedFiltersAndPages() throws Exception {
        Long userId = filledUser("list-rec-page@example.com");
        JobPosting backend1 = posting(content(null, JobCategory.BACKEND, null, null, null));
        JobPosting design = posting(content(null, JobCategory.DESIGN, null, null, null));
        JobPosting backend2 = posting(content(null, JobCategory.BACKEND, null, null, null));
        posting(content(null, JobCategory.BACKEND, null, null, null));
        for (JobPosting posting : List.of(backend1, design, backend2)) {
            recommend(userId, posting);
        }

        String first = recommended(userId, "jobCategories", "BACKEND", "size", "1")
                .andExpect(
                        jsonPath("$.data.items[*].id", contains(backend1.getId().intValue())))
                .andExpect(jsonPath("$.data.totalCount").value(2))
                .andExpect(jsonPath("$.data.hasNext").value(true))
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertListed(
                recommended(
                                userId,
                                "jobCategories",
                                "BACKEND",
                                "size",
                                "1",
                                "cursor",
                                JsonPath.read(first, "$.data.nextCursor"))
                        .andExpect(jsonPath("$.data.hasNext").value(false))
                        .andExpect(jsonPath("$.data.totalCount").value(2)),
                backend2);
        recommended(userId, "query", "없는검색어").andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    @DisplayName("홈의 추천 공고에도 점수가 없는 공고는 나오지 않는다")
    void homeSkipsUnscored() throws Exception {
        Long userId = filledUser("list-rec-home@example.com");
        // 홈은 대표 이력서가 있어야 추천을 준다.
        new RecommendationFixture(jdbc).base(userId, "RESUME");
        JobPosting scored = crawled(null);
        JobPosting unscored = crawled(null);
        recommend(userId, scored);
        score(userId, unscored, null, true);

        mockMvc.perform(get("/api/v1/home").with(login(userId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath(
                        "$.data.recommendations.items[*].id",
                        contains(scored.getId().intValue())));
    }

    private Long filledUser(String email) {
        Long userId = PostingFixture.insertUser(jdbc, email);
        jdbc.update("insert into career_profiles (user_id, career_years) values (?, 3)", userId);
        jdbc.update("insert into career_profile_job_categories (user_id, job_category) values (?, 'BACKEND')", userId);
        jdbc.update(
                "insert into career_profile_skills (user_id, skill_id) select ?, id from skills where name = 'Java'",
                userId);
        return userId;
    }

    private void recommend(Long userId, JobPosting posting) {
        score(userId, posting, "90.00", true);
    }

    private void score(Long userId, JobPosting posting, String total, boolean recommended) {
        em.flush();
        jdbc.update(
                "insert into recommendation_scores (user_id, posting_id, total_score, is_recommended, calculated_at)"
                        + " values (?, ?, ?, ?, now())",
                userId,
                posting.getId(),
                total,
                recommended);
    }

    /** 이 테스트의 회사 공고만 보는 추천 목록. 뒤의 값은 이름과 값의 짝이다. */
    private ResultActions recommended(Long userId, String... params) throws Exception {
        MockHttpServletRequestBuilder request =
                get(URL).param("view", "RECOMMENDED").with(login(userId));
        boolean searched = false;
        for (int i = 0; i < params.length; i += 2) {
            request.param(params[i], params[i + 1]);
            searched |= params[i].equals("query");
        }
        if (!searched) {
            request.param("query", COMPANY);
        }
        return mockMvc.perform(request);
    }

    @Test
    @DisplayName("query 는 제목에 글자가 들어 있어도 찾는다")
    void titleQuery() throws Exception {
        JobPosting matched = posting(new PostingContent("목록시험직무 담당자", null, "경력", null, null, null, null, null, null));
        crawled(null);

        assertListed(mockMvc.perform(get(URL).param("query", " 시험직무 ")), matched);
    }

    @Test
    @DisplayName("검색어는 앞뒤 빈칸을 뺀 두 글자부터 받고, 빈 검색어는 검색하지 않은 것과 같다")
    void shortQuery() throws Exception {
        for (String query : List.of("록", "  록  ")) {
            mockMvc.perform(get(URL).param("query", query))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                    .andExpect(jsonPath("$.error.fieldErrors[0].field").value("query"))
                    .andExpect(jsonPath("$.error.fieldErrors[0].reason").value("검색어는 두 글자 이상 입력해 주세요."));
        }
        mockMvc.perform(get(URL).param("query", "   ")).andExpect(status().isOk());
        mockMvc.perform(get(URL).param("query", "목록")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("% 는 글자 그대로 찾는다")
    void specialQuery() throws Exception {
        crawled(null);

        mockMvc.perform(get(URL).param("query", "목록%상사"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    @Test
    @DisplayName("만료된 토큰이면 목록도 401 TOKEN_EXPIRED 이고, 잘못된 토큰이면 로그인 전처럼 준다")
    void badToken() throws Exception {
        Long userId = PostingFixture.insertUser(jdbc, "list-expired@example.com");
        JobPosting crawled = crawled(null);
        imported(userId);
        persist(new Application(userId, crawled));
        // 유효 시간이 1나노초라 만들자마자 만료된다 (만료 시각은 초 아래를 버린다).
        String expired = new JwtProvider(new JwtProperties(jwtProperties.secret(), Duration.ofNanos(1)))
                .createAccessToken(userId);

        for (String view : List.of("", "ALL", "SAVED", "RECOMMENDED")) {
            MockHttpServletRequestBuilder request = get(URL).header(HttpHeaders.AUTHORIZATION, "Bearer " + expired);
            if (!view.isEmpty()) {
                request.param("view", view);
            }
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("TOKEN_EXPIRED"));
        }
        // 명세 0-1 은 공개 조회에 잘못된 토큰이 온 경우를 정하지 않았다.
        assertListed(
                mockMvc.perform(get(URL).param("query", COMPANY).header(HttpHeaders.AUTHORIZATION, "Bearer broken"))
                        .andExpect(jsonPath("$.data.items[0].myApplication").value(nullValue())),
                crawled);
    }

    @Test
    @DisplayName("view 를 !view 로 보내도 로그인하지 않으면 401 이다")
    void prefixedViewNeedsLogin() throws Exception {
        for (String view : List.of("SAVED", "RECOMMENDED")) {
            mockMvc.perform(get(URL).param("!view", view))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("LOGIN_REQUIRED"));
        }
    }

    @Test
    @DisplayName("필터 값의 빈 항목은 버린다")
    void emptyFilterValues() throws Exception {
        Region seoul = persist(new Region("목록시험빈값지역"));
        JobPosting matched = posting(content(null, JobCategory.BACKEND, 1, 3, seoul));

        assertListed(filtered("regionIds", seoul.getId() + ","), matched);
        assertListed(filtered("careerRanges", "Y1_3,"), matched);
        assertListed(
                mockMvc.perform(get(URL).param("query", COMPANY)
                        .param("regionIds", seoul.getId().toString(), "")
                        .param("skillIds", "")
                        .param("jobCategories", "BACKEND,")
                        .param("careerRanges", "Y1_3", "")),
                matched);
    }

    @Test
    @DisplayName("로그인해도 남이 가져온 공고는 ALL 과 SAVED 에 없다")
    void othersImportedHidden() throws Exception {
        Long userId = PostingFixture.insertUser(jdbc, "list-isolation@example.com");
        Long otherUserId = PostingFixture.insertUser(jdbc, "list-isolation-other@example.com");
        JobPosting crawled = crawled(null);
        JobPosting others = imported(otherUserId);
        persist(new Application(userId, crawled));
        // 담기 API 는 남의 공고를 막지만, 지원 줄이 있어도 목록에는 나오지 않아야 한다.
        persist(new Application(userId, others));

        for (String view : List.of("ALL", "SAVED")) {
            assertListed(
                    mockMvc.perform(get(URL).param("query", COMPANY)
                                    .param("view", view)
                                    .with(login(userId)))
                            .andExpect(jsonPath("$.data.totalCount").value(1)),
                    crawled);
        }
    }

    /** 접수 중 5개, 마감된 9개. 돌려주는 순서가 hideClosed=false 의 순서다. */
    private List<JobPosting> mixedPostings() {
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        // 만드는 순서(id)는 기대하는 순서와 다르게 섞는다.
        JobPosting unknown1 = crawled(null);
        JobPosting open1 = crawled(null);
        JobPosting expired10 = crawled(today.minusDays(10));
        JobPosting later = crawled(today.plusDays(5));
        JobPosting removedNoDeadline = crawled(null);
        JobPosting expired1 = crawled(today.minusDays(1));
        JobPosting today1 = crawled(today);
        JobPosting removedEarly = crawled(today.plusDays(30));
        JobPosting removedAfterDeadline = crawled(today.minusDays(20));
        JobPosting today2 = crawled(today);
        JobPosting removedBeforeDeadline = crawled(today.minusDays(2));
        JobPosting expired1Again = crawled(today.minusDays(1));
        JobPosting open2 = crawled(null);
        JobPosting unknown2 = crawled(today.plusDays(3));

        // expired1, expired1Again 은 마감일이 지났지만 아직 OPEN 이다.
        close(expired10, null);
        close(removedNoDeadline, today.minusDays(3));
        close(removedEarly, today.minusDays(5));
        close(removedAfterDeadline, today);
        close(removedBeforeDeadline, today.minusDays(7));
        close(unknown1, null);
        close(unknown2, null);
        em.clear();

        return List.of(
                today1,
                today2,
                later,
                open1,
                open2,
                expired1,
                expired1Again,
                removedNoDeadline,
                removedEarly,
                removedBeforeDeadline,
                expired10,
                removedAfterDeadline,
                unknown1,
                unknown2);
    }

    private void close(JobPosting posting, LocalDate removedOn) {
        em.flush();
        jdbc.update(
                "update job_postings set status = 'CLOSED', source_removed_at = ? where id = ?",
                removedOn == null ? null : removedOn.atTime(4, 0),
                posting.getId());
    }

    private static RequestPostProcessor login(Long userId) {
        return authentication(
                UsernamePasswordAuthenticationToken.authenticated(new LoginUser(userId), null, List.of()));
    }

    private JobPosting crawled(LocalDate deadline) {
        JobPosting posting = JobPosting.crawled(company, url(), content(deadline));
        em.persist(posting);
        return posting;
    }

    private JobPosting imported(Long ownerUserId) {
        JobPosting posting = JobPosting.importedBy(ownerUserId, company, url(), content(null));
        em.persist(posting);
        return posting;
    }

    private JobPosting posting(PostingContent content) {
        return persist(JobPosting.crawled(company, url(), content));
    }

    private <T> T persist(T entity) {
        em.persist(entity);
        return entity;
    }

    private ResultActions filtered(String name, String value) throws Exception {
        return mockMvc.perform(get(URL).param("query", COMPANY).param(name, value));
    }

    private static void assertListed(ResultActions result, JobPosting... postings) throws Exception {
        result.andExpect(status().isOk())
                .andExpect(jsonPath(
                        "$.data.items[*].id",
                        contains(Stream.of(postings)
                                .map(posting -> posting.getId().intValue())
                                .toArray(Integer[]::new))));
    }

    private String url() {
        return "https://example.com/jobs/list-" + sequence++;
    }

    private static PostingContent content(LocalDate deadline) {
        return content(deadline, null, null, null, null);
    }

    private static PostingContent content(
            LocalDate deadline, JobCategory jobCategory, Integer min, Integer max, Region region) {
        return new PostingContent("회계 담당자", jobCategory, "경력", min, max, deadline, region, null, null);
    }
}
