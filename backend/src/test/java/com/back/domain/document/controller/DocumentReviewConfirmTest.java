package com.back.domain.document.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.domain.document.support.DocumentFixture;
import com.back.domain.recommendation.event.RecommendationStale;
import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 검토 결과 확인 후 저장 (명세 3-16). 롤백을 실제로 보려고 @Transactional 을 붙이지 않는다. */
@IntegrationTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class DocumentReviewConfirmTest {

    private static final long UNKNOWN = 999_999_999L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    private DocumentFixture fixture;
    private Long userId;
    private Long versionId;
    private Long reviewId;
    private Long java;
    private Long spring;
    private Long toeic;
    private Long seoul;

    @BeforeEach
    void setUp(@Value("${app.storage.path}") String folder) throws Exception {
        fixture = new DocumentFixture(jdbc, folder);
        java = idOf("skills", "Java");
        spring = idOf("skills", "Spring");
        toeic = idOf("skills", "TOEIC");
        seoul = idOf("regions", "서울");
        userId = verifiedUser();
        versionId = addVersion(userId, "RESUME");
        reviewId = fixture.addReview(versionId, "AI");
        jdbc.update(
                "insert into normalized_document_skills (normalized_document_id, skill_id, origin) values (?, ?, 'AI')",
                reviewId,
                java);
    }

    @AfterEach
    void tearDown() throws Exception {
        fixture.clean();
    }

    @Test
    @DisplayName("검토 결과, 베이스, 프로필이 함께 바뀌고 추천은 한 번만 다시 계산하라고 알린다")
    void confirmAll() throws Exception {
        setOtherBase();

        String response = body(confirm(reviewId, request(review(java, spring), true, profileWithScore(toeic, 900)))
                .andExpect(status().isOk()));

        assertThat(JsonPath.<Map<String, Object>>read(response, "$.data"))
                .isEqualTo(Map.of(
                        "reviewId",
                        reviewId.intValue(),
                        "documentVersionId",
                        versionId.intValue(),
                        "docType",
                        "RESUME",
                        "isBase",
                        true,
                        "careerProfileSaved",
                        true));
        String saved = body(perform(userId, get("/api/v1/document-versions/{id}/review", versionId)));
        assertThat(JsonPath.<List<String>>read(saved, "$.data.skills[?(@.name == 'Java')].origin"))
                .containsExactly("AI");
        assertThat(JsonPath.<List<String>>read(saved, "$.data.skills[?(@.name == 'Spring')].origin"))
                .containsExactly("USER");
        assertThat(baseVersion()).containsExactly(versionId);
        perform(userId, get("/api/v1/users/me/career-profile"))
                .andExpect(jsonPath("$.data.jobCategories[0]").value("BACKEND"))
                .andExpect(jsonPath("$.data.careerYears").value(2))
                .andExpect(jsonPath("$.data.education").value("BACHELOR"))
                .andExpect(jsonPath("$.data.skills[0].name").value("TOEIC"))
                .andExpect(jsonPath("$.data.skills[0].score").value(900))
                .andExpect(jsonPath("$.data.companySizes[0]").value("STARTUP"))
                .andExpect(jsonPath("$.data.regions[0].name").value("서울"));
        assertThat(staleCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("마지막인 프로필 저장이 실패하면 앞에서 바꾼 검토 결과와 베이스도 그대로다")
    void profileFails() throws Exception {
        Long other = setOtherBase();
        String before = snapshot();

        expectError(confirm(reviewId, request(review(spring), true, profile(UNKNOWN))), 400, "UNKNOWN_SKILL");
        assertThat(snapshot()).isEqualTo(before);
        expectError(
                confirm(reviewId, request(review(spring), true, profileWithScore(toeic, 991))),
                400,
                "VALIDATION_FAILED");
        assertThat(snapshot()).isEqualTo(before);
        jdbc.update("update users set phone_verified_at = null where id = ?", userId);
        expectError(confirm(reviewId, request(review(spring), true, profile(java))), 409, "PHONE_NOT_VERIFIED");
        assertThat(snapshot()).isEqualTo(before);

        assertThat(baseVersion()).containsExactly(other);
        assertThat(fixture.count("career_profiles")).isZero();
    }

    @Test
    @DisplayName("검토 결과를 고치다 실패하면 베이스와 프로필도 그대로다")
    void reviewFails() throws Exception {
        String before = snapshot();

        expectError(confirm(reviewId, request(review(UNKNOWN), true, profile(java))), 400, "UNKNOWN_SKILL");

        assertThat(snapshot()).isEqualTo(before);
        assertThat(baseVersion()).isEmpty();
        assertThat(fixture.count("career_profiles")).isZero();
    }

    @Test
    @DisplayName("careerProfile 이 null 이면 프로필은 그대로이고, 휴대폰 인증을 하지 않아도 된다")
    void withoutProfile() throws Exception {
        jdbc.update("update users set phone_verified_at = null where id = ?", userId);
        jdbc.update("insert into career_profiles (user_id, career_years) values (?, 7)", userId);
        String profile = body(perform(userId, get("/api/v1/users/me/career-profile")));

        confirm(reviewId, request(review(spring), true, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isBase").value(true))
                .andExpect(jsonPath("$.data.careerProfileSaved").value(false));

        assertThat(body(perform(userId, get("/api/v1/users/me/career-profile"))))
                .isEqualTo(profile);
        assertThat(baseVersion()).containsExactly(versionId);
        assertThat(staleCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("registerAsBase 가 false 면 베이스가 비어 있을 때만 베이스가 된다")
    void registerAsBase() throws Exception {
        confirm(reviewId, request(null, false, null))
                .andExpect(jsonPath("$.data.isBase").value(true));
        assertThat(baseVersion()).containsExactly(versionId);
        assertThat(staleCount()).isEqualTo(1);

        Long next = fixture.addReview(addVersion(userId, "RESUME"), "AI");
        confirm(next, request(review(spring), false, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.isBase").value(false));
        assertThat(baseVersion()).containsExactly(versionId);
        assertThat(staleCount()).isEqualTo(1); // 베이스가 아닌 결과를 고친 것은 추천과 상관없다
    }

    @Test
    @DisplayName("이미 베이스인 결과는 고쳤을 때만 추천을 다시 계산하고, 바뀐 것이 없으면 하지 않는다")
    void alreadyBase() throws Exception {
        fixture.setBase(userId, "RESUME", versionId);

        confirm(reviewId, request(null, true, null))
                .andExpect(jsonPath("$.data.isBase").value(true));
        assertThat(staleCount()).isZero();

        confirm(reviewId, request(review(spring), false, null))
                .andExpect(jsonPath("$.data.isBase").value(true));
        assertThat(staleCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("이력서가 아닌 검토에 careerProfile 을 보내면 400 이고, 보내지 않으면 저장된다")
    void notResume() throws Exception {
        for (String docType : List.of("PORTFOLIO", "COVER_LETTER")) {
            Long review = fixture.addReview(addVersion(userId, docType), "AI");

            expectError(confirm(review, request(null, true, profile(java))), 400, "NOT_A_RESUME");
            assertThat(fixture.count("base_documents")).isZero();
            confirm(review, request(null, true, null))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.docType").value(docType));
            jdbc.update("delete from base_documents where user_id = ?", userId);
        }
        assertThat(fixture.count("career_profiles")).isZero();
    }

    @Test
    @DisplayName("로그인하지 않으면 401, 없거나 남의 검토는 404, 모양이 틀리면 400 이다")
    void rejected() throws Exception {
        String request = request(null, true, null);
        Long others = fixture.addReview(addVersion(verifiedUser(), "RESUME"), "AI");

        mockMvc.perform(post("/api/v1/document-reviews/{id}/confirm", reviewId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isUnauthorized());
        expectError(confirm(others, request), 404, "NOT_FOUND");
        expectError(confirm(Long.MAX_VALUE, request), 404, "NOT_FOUND");
        for (String wrong : List.of(
                "{}",
                "{\"review\": {}, \"registerAsBase\": true}",
                "{\"registerAsBase\": true, \"careerProfile\": {}}")) {
            expectError(confirm(reviewId, wrong), 400, "VALIDATION_FAILED");
        }
        assertThat(fixture.count("base_documents")).isZero();
    }

    // 스킬을 하나와 셋으로 번갈아 보낸다. READ_COMMITTED 를 빼면 옆 회원의 줄과 서로 기다려 교착 상태가 난다.
    @Test
    @DisplayName("서로 다른 회원들이 동시에 확인 저장해도 모두 성공한다")
    void otherUsersTogether() throws Exception {
        List<Long> users = new ArrayList<>();
        List<Long> reviews = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            Long user = verifiedUser();
            users.add(user);
            reviews.add(fixture.addReview(addVersion(user, "RESUME"), "AI"));
        }

        List<Integer> statuses = new ArrayList<>();
        for (int round = 0; round < 30; round++) {
            Long[] skills = round % 2 == 0 ? new Long[] {spring} : new Long[] {java, spring, toeic};
            String request = request(review(skills), true, profile(skills));
            List<Callable<ResultActions>> calls = new ArrayList<>();
            for (int i = 0; i < users.size(); i++) {
                Long user = users.get(i);
                Long review = reviews.get(i);
                calls.add(() -> confirm(user, review, request));
            }
            statuses.addAll(together(calls));
        }

        assertThat(statuses).hasSize(240).containsOnly(200);
    }

    // 회원 행 잠금을 빼면 500 이 난다. 문서 삭제와 겹친 저장은 거의 늘 그렇다.
    @Test
    @DisplayName("같은 회원이 확인 저장을 동시에 보내면 모두 성공하고, 그 문서를 지우는 것과 겹쳐도 200 이나 404 다")
    void sameUserTogether() throws Exception {
        List<Integer> saved = new ArrayList<>();
        List<Integer> deleting = new ArrayList<>();
        for (int round = 0; round < 30; round++) {
            Long document = fixture.addDocument(userId, "RESUME", "지울 문서");
            Long doomed = fixture.addReview(fixture.addVersion(document, 1, null, "본문"), "AI");
            List<Integer> statuses = together(List.of(
                    () -> confirm(reviewId, request(review(spring), true, profile(spring))),
                    () -> confirm(reviewId, request(review(java, toeic), true, profile(java, toeic))),
                    () -> confirm(doomed, request(review(java), true, profile(java))),
                    () -> perform(userId, delete("/api/v1/documents/{id}", document))));
            saved.addAll(statuses.subList(0, 2));
            deleting.add(statuses.get(2));
            assertThat(statuses.get(3)).isEqualTo(200);
        }

        assertThat(saved).hasSize(60).containsOnly(200);
        assertThat(deleting).hasSize(30).isSubsetOf(200, 404);
    }

    // ---------- 도우미 ----------

    /** 모두 한꺼번에 시작하고 상태 코드를 보낸 순서대로 모은다. */
    private static List<Integer> together(List<Callable<ResultActions>> calls) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(calls.size())) {
            List<Future<Integer>> futures = new ArrayList<>();
            for (Callable<ResultActions> call : calls) {
                futures.add(executor.submit(() -> {
                    start.await();
                    return call.call().andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> future : futures) {
                statuses.add(future.get());
            }
        }
        return statuses;
    }

    private Long verifiedUser() {
        Long user = fixture.createUser();
        jdbc.update("update users set phone_verified_at = now(6) where id = ?", user);
        return user;
    }

    private Long addVersion(Long user, String docType) {
        return fixture.addVersion(fixture.addDocument(user, docType, "문서"), 1, null, "본문");
    }

    private Long setOtherBase() {
        Long other = addVersion(userId, "RESUME");
        fixture.addReview(other, "AI");
        fixture.setBase(userId, "RESUME", other);
        return other;
    }

    /** 검토 결과, 베이스, 프로필을 모두 읽은 글. */
    private String snapshot() throws Exception {
        return body(perform(userId, get("/api/v1/document-versions/{id}/review", versionId)))
                + body(perform(userId, get("/api/v1/base-documents")))
                + body(perform(userId, get("/api/v1/users/me/career-profile")));
    }

    private List<Long> baseVersion() {
        return jdbc.queryForList(
                "select document_version_id from base_documents where user_id = ? and doc_type = 'RESUME'",
                Long.class,
                userId);
    }

    private long staleCount() {
        return events.stream(RecommendationStale.User.class)
                .filter(event -> event.userId() == userId)
                .count();
    }

    private Long idOf(String table, String name) {
        return jdbc.queryForObject("select id from " + table + " where name = ?", Long.class, name);
    }

    private static String request(String review, boolean registerAsBase, String careerProfile) {
        return "{\"review\": %s, \"registerAsBase\": %s, \"careerProfile\": %s}"
                .formatted(review, registerAsBase, careerProfile);
    }

    private static String review(Long... skills) {
        return """
                {"jobCategories": ["BACKEND"], "careerYears": 2, "education": "BACHELOR", "regionIds": [],
                 "skills": %s, "talentTagIds": [], "experiences": []}""".formatted(withoutScore(skills));
    }

    private String profile(Long... skills) {
        return profileOf(withoutScore(skills));
    }

    private String profileWithScore(Long skill, int score) {
        return profileOf("[{\"id\": %d, \"score\": %d}]".formatted(skill, score));
    }

    private String profileOf(String skills) {
        return """
                {"jobCategories": ["BACKEND"], "careerYears": 2, "education": "BACHELOR", "skills": %s,
                 "companySizes": ["STARTUP"], "regionIds": [%d]}""".formatted(skills, seoul);
    }

    private static String withoutScore(Long... skills) {
        return Stream.of(skills).map("{\"id\": %d}"::formatted).toList().toString();
    }

    private ResultActions confirm(Long review, String request) throws Exception {
        return confirm(userId, review, request);
    }

    private ResultActions confirm(Long user, Long review, String request) throws Exception {
        return perform(
                user, post("/api/v1/document-reviews/{id}/confirm", review).content(request));
    }

    private ResultActions perform(Long user, MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON)
                .with(authentication(
                        UsernamePasswordAuthenticationToken.authenticated(new LoginUser(user), null, List.of()))));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static void expectError(ResultActions result, int status, String code) throws Exception {
        result.andExpect(status().is(status)).andExpect(jsonPath("$.error.code").value(code));
    }
}
