package com.back.domain.career.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.back.global.security.LoginUser;
import com.back.support.IntegrationTest;
import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/**
 * 커리어 프로필 보기와 저장 (명세 0-D, 0-E).
 *
 * <p>실제로 커밋된 값을 보려고 테스트에 @Transactional 을 붙이지 않는다. 넣은 줄은 tearDown 에서 지운다.
 */
@IntegrationTest
@AutoConfigureMockMvc
class CareerProfileControllerTest {

    private static final String URL = "/api/v1/users/me/career-profile";
    private static final int MAX_SCORE = 990;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PasswordEncoder passwordEncoder;

    private final String suffix = UUID.randomUUID().toString();
    private final List<Long> skillIds = new ArrayList<>();
    private final List<Long> userIds = new ArrayList<>();

    private Long userId;
    private Long java;
    private Long toeic;
    private Long seoul;
    private Long remote;

    @BeforeEach
    void setUp() {
        userId = insertVerifiedUser();
        java = insertSkill("Java-" + suffix, null);
        toeic = insertSkill("토익-" + suffix, MAX_SCORE);
        seoul = regionId("서울");
        remote = regionId("원격");
    }

    @AfterEach
    void tearDown() {
        userIds.forEach(id -> jdbc.update("delete from users where id = ?", id));
        skillIds.forEach(id -> jdbc.update("delete from skills where id = ?", id));
    }

    @Test
    @DisplayName("프로필이 아직 없으면 빈 목록과 null 을 준다")
    void getEmpty() throws Exception {
        load(userId).andExpect(status().isOk()).andExpect(content().json("""
                        {"success": true, "data": {"jobCategories": [], "careerYears": null, "education": null,
                         "skills": [], "companySizes": [], "regions": [], "updatedAt": null}}
                        """, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("저장하면 저장한 모양을 주고, 다시 읽어도 똑같다. 점수가 없는 스킬은 score 가 null 이다")
    void saveAndGet() throws Exception {
        String saved =
                body(save(userId, """
                        {"jobCategories": ["FULLSTACK", "BACKEND"], "careerYears": 2, "education": "BACHELOR",
                         "skills": [{"id": %d, "score": 900}, {"id": %d}],
                         "companySizes": ["MID", "STARTUP"], "regionIds": [%d, %d]}
                        """.formatted(toeic, java, remote, seoul)).andExpect(status().isOk()));

        String updatedAt = JsonPath.read(saved, "$.data.updatedAt");
        assertThat(updatedAt).matches("\\d{4}-\\d{2}-\\d{2}T[0-9:.]+\\+09:00");
        String expected = """
                {"success": true, "data": {"jobCategories": ["BACKEND", "FULLSTACK"], "careerYears": 2,
                 "education": "BACHELOR",
                 "skills": [{"id": %d, "name": "Java-%s", "score": null, "maxScore": null},
                            {"id": %d, "name": "토익-%s", "score": 900, "maxScore": 990}],
                 "companySizes": ["STARTUP", "MID"],
                 "regions": [{"id": %d, "name": "서울"}, {"id": %d, "name": "원격"}],
                 "updatedAt": "%s"}}
                """.formatted(java, suffix, toeic, suffix, seoul, remote, updatedAt);
        load(userId)
                .andExpect(content().json(expected, JsonCompareMode.STRICT))
                .andExpect(content().json(saved, JsonCompareMode.STRICT));
    }

    @Test
    @DisplayName("다시 저장하면 전체가 바뀐다. 빠진 항목은 지워진다")
    void replaceAll() throws Exception {
        save(userId, """
                {"jobCategories": ["BACKEND", "DATA"], "careerYears": 2, "education": "BACHELOR",
                 "skills": [{"id": %d}, {"id": %d, "score": 900}],
                 "companySizes": ["MID", "LARGE"], "regionIds": [%d, %d]}
                """.formatted(java, toeic, seoul, remote)).andExpect(status().isOk());

        save(userId, """
                {"jobCategories": ["DATA", "INFRA"], "careerYears": null, "education": null,
                 "skills": [{"id": %d}], "companySizes": [], "regionIds": [%d]}
                """.formatted(java, remote)).andExpect(status().isOk());

        load(userId)
                .andExpect(jsonPath("$.data.jobCategories").value(contains("DATA", "INFRA")))
                .andExpect(jsonPath("$.data.careerYears").isEmpty())
                .andExpect(jsonPath("$.data.education").isEmpty())
                .andExpect(jsonPath("$.data.skills.length()").value(1))
                .andExpect(jsonPath("$.data.skills[0].id").value(java))
                .andExpect(jsonPath("$.data.companySizes").isEmpty())
                .andExpect(jsonPath("$.data.regions.length()").value(1))
                .andExpect(jsonPath("$.data.regions[0].id").value(remote));
    }

    @Test
    @DisplayName("같은 스킬의 점수를 바꾸고, 점수를 빼면 지워진다. 스킬만 바뀌어도 updatedAt 이 바뀐다")
    void changeScore() throws Exception {
        String first = body(save(userId, skills(toeic, 800)).andExpect(status().isOk()));

        String second = body(save(userId, skills(toeic, 900)).andExpect(status().isOk()));
        assertThat(scores()).containsExactly(900);
        assertThat(JsonPath.<String>read(second, "$.data.updatedAt"))
                .isNotEqualTo(JsonPath.<String>read(first, "$.data.updatedAt"));
        load(userId).andExpect(content().json(second, JsonCompareMode.STRICT));

        save(userId, skills(toeic, null)).andExpect(status().isOk());
        assertThat(scores()).containsExactly((Integer) null);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, MAX_SCORE})
    @DisplayName("0점과 만점은 저장된다")
    void scoreInRange(int score) throws Exception {
        save(userId, skills(toeic, score))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.skills[0].score").value(score));
        assertThat(scores()).containsExactly(score);
    }

    @Test
    @DisplayName("0보다 작은 점수는 어느 칸이 틀렸는지와 함께 거절한다")
    void negativeScore() throws Exception {
        save(userId, skills(toeic, -1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("skills[0].score"));
        assertNothingSaved();
    }

    @Test
    @DisplayName("만점을 넘은 점수는 만점을 알려 주며 거절한다")
    void scoreOverMax() throws Exception {
        save(userId, skills(toeic, MAX_SCORE + 1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.message").value("토익-" + suffix + " 점수는 0점부터 990점까지 넣을 수 있어요."))
                .andExpect(jsonPath("$.error.details.skillId").value(toeic))
                .andExpect(jsonPath("$.error.details.maxScore").value(MAX_SCORE));
        assertNothingSaved();
    }

    @Test
    @DisplayName("만점이 없는 스킬에 점수를 넣으면 거절한다. 0점도 마찬가지다")
    void scoreOnSkillWithoutMax() throws Exception {
        save(userId, skills(java, 0))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.details.skillId").value(java));
        assertNothingSaved();
    }

    // 잘라서 보면 990.9 는 만점, -0.5 는 0점이 되어 검사를 빠져나간다.
    @ParameterizedTest
    @ValueSource(strings = {"900.5", "990.9", "-0.5"})
    @DisplayName("소수 점수는 잘라서 저장하지 않고 거절한다")
    void decimalScore(String score) throws Exception {
        save(userId, request("[]", "2", "[{\"id\": %d, \"score\": %s}]".formatted(toeic, score), "[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("skills[0].score"));
        assertNothingSaved();
    }

    @Test
    @DisplayName("같은 스킬을 두 번 보내면 점수가 같아도 거절한다")
    void duplicatedSkill() throws Exception {
        save(
                        userId,
                        request(
                                "[\"BACKEND\"]",
                                "2",
                                "[{\"id\": %d, \"score\": 900}, {\"id\": %d, \"score\": 900}]".formatted(toeic, toeic),
                                "[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.details.skillId").value(toeic));
        assertNothingSaved();
    }

    @Test
    @DisplayName("없는 스킬과 없는 지역은 그 id 와 함께 거절한다")
    void unknownIds() throws Exception {
        save(userId, request("[]", "2", "[{\"id\": %d}, {\"id\": 999999999}]".formatted(java), "[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("UNKNOWN_SKILL"))
                .andExpect(jsonPath("$.error.details.skillIds").value(contains(999999999)));
        save(userId, request("[]", "2", "[]", "[%d, 999999999]".formatted(seoul)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("UNKNOWN_REGION"))
                .andExpect(jsonPath("$.error.details.regionIds").value(contains(999999999)));
        assertNothingSaved();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 60})
    @DisplayName("연차 0과 60은 저장된다")
    void careerYearsInRange(int careerYears) throws Exception {
        save(userId, request("[]", String.valueOf(careerYears), "[]", "[]")).andExpect(status().isOk());
        load(userId).andExpect(jsonPath("$.data.careerYears").value(careerYears));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "61", "-0.9", "60.9", "2.5"})
    @DisplayName("0부터 60까지의 정수가 아닌 연차는 거절한다")
    void wrongCareerYears(String careerYears) throws Exception {
        save(userId, request("[]", careerYears, "[]", "[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("careerYears"));
        assertNothingSaved();
    }

    @Test
    @DisplayName("직무, 기업 선호, 지역을 두 번 보내면 하나로 합친다")
    void mergeDuplicates() throws Exception {
        save(userId, """
                {"jobCategories": ["BACKEND", "BACKEND"], "careerYears": 2, "education": null, "skills": [],
                 "companySizes": ["MID", "MID"], "regionIds": [%d, %d]}
                """.formatted(seoul, seoul))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.jobCategories.length()").value(1))
                .andExpect(jsonPath("$.data.companySizes.length()").value(1))
                .andExpect(jsonPath("$.data.regions.length()").value(1));
    }

    @Test
    @DisplayName("skills 대신 예전 모양 skillIds 로 보내면 거절하고, 저장된 스킬은 그대로 둔다")
    void oldShape() throws Exception {
        save(userId, skills(toeic, 900)).andExpect(status().isOk());

        save(userId, """
                {"jobCategories": ["BACKEND"], "careerYears": 2, "education": null,
                 "skillIds": [%d], "companySizes": [], "regionIds": []}
                """.formatted(java))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fieldErrors[0].field").value("skills"));

        assertThat(scores()).containsExactly(900);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[null]", "[{\"score\": 900}]"})
    @DisplayName("스킬 자리에 null 이 있거나 id 가 없으면 500 이 아니라 400 이다")
    void brokenSkill(String skills) throws Exception {
        save(userId, request("[]", "2", skills, "[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"));
    }

    @Test
    @DisplayName("휴대폰 인증을 하지 않았으면 409 이고 아무것도 저장하지 않는다")
    void phoneNotVerified() throws Exception {
        jdbc.update("update users set phone_verified_at = null where id = ?", userId);

        save(userId, skills(toeic, 900))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PHONE_NOT_VERIFIED"));
        assertNothingSaved();
    }

    @Test
    @DisplayName("다른 회원의 프로필과 섞이지 않는다")
    void otherUser() throws Exception {
        Long otherId = insertVerifiedUser();
        save(userId, skills(toeic, 900)).andExpect(status().isOk());
        String mine = body(load(userId));

        load(otherId).andExpect(jsonPath("$.data.skills").isEmpty());
        save(otherId, skills(toeic, 500)).andExpect(status().isOk());

        load(userId).andExpect(content().json(mine, JsonCompareMode.STRICT));
        load(otherId).andExpect(jsonPath("$.data.skills[0].score").value(500));
    }

    @Test
    @DisplayName("로그인하지 않으면 보기와 저장 모두 401 이다")
    void loginRequired() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
        mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON).content(skills(toeic, 900)))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @DisplayName("같은 회원이 동시에 저장해도 모두 성공하고, 한 요청의 값만 통째로 남는다")
    void saveTogether(boolean profileExists) throws Exception {
        if (profileExists) {
            save(userId, skills(toeic, 1)).andExpect(status().isOk());
        }
        // 짝수 요청과 홀수 요청은 모든 칸이 다르다. 섞이면 어느 쪽과도 같지 않다.
        List<String> requests = List.of("""
                        {"jobCategories": ["BACKEND"], "careerYears": 1, "education": "BACHELOR",
                         "skills": [{"id": %d, "score": 100}], "companySizes": ["MID"], "regionIds": [%d]}
                        """.formatted(toeic, seoul), """
                        {"jobCategories": ["DATA", "INFRA"], "careerYears": 2, "education": "MASTER",
                         "skills": [{"id": %d, "score": 200}, {"id": %d}], "companySizes": ["LARGE"],
                         "regionIds": [%d]}
                        """.formatted(toeic, java, remote));
        int count = 8;
        CountDownLatch start = new CountDownLatch(1);
        List<String> responses = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(count)) {
            List<Future<String>> futures = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                String request = requests.get(i % 2);
                futures.add(executor.submit(() -> {
                    start.await();
                    return body(save(userId, request).andExpect(status().isOk()));
                }));
            }
            start.countDown();
            for (Future<String> future : futures) {
                responses.add(future.get());
            }
        }

        // 마지막으로 저장된 요청의 응답과 지금 값이 똑같아야 한다.
        assertThat(responses).contains(body(load(userId)));
    }

    // 스킬을 하나와 넷으로 번갈아 바꾼다. 늘 같은 스킬로 되풀이하면 처음 한 번 말고는 교착 상태가 잘 나지 않는다.
    @Test
    @DisplayName("서로 다른 회원들이 이미 있는 프로필을 동시에 다시 저장해도 모두 성공한다")
    void otherUsersSaveTogether() throws Exception {
        int count = 8;
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            ids.add(insertVerifiedUser());
        }
        Long skill3 = insertSkill("Kotlin-" + suffix, null);
        Long skill4 = insertSkill("오픽-" + suffix, MAX_SCORE);
        for (Long id : ids) {
            save(id, skills(toeic, 1)).andExpect(status().isOk());
        }

        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(count)) {
            for (int round = 0; round < 30; round++) {
                String request = round % 2 == 1
                        ? skills(toeic, round)
                        : request(
                                "[\"BACKEND\"]",
                                "2",
                                "[{\"id\": %d}, {\"id\": %d, \"score\": %d}, {\"id\": %d}, {\"id\": %d, \"score\": %d}]"
                                        .formatted(java, toeic, round, skill3, skill4, round),
                                "[]");
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Integer>> futures = new ArrayList<>();
                for (Long id : ids) {
                    futures.add(executor.submit(() -> {
                        start.await();
                        return save(id, request).andReturn().getResponse().getStatus();
                    }));
                }
                start.countDown();
                for (Future<Integer> future : futures) {
                    statuses.add(future.get());
                }
            }
        }

        assertThat(statuses).hasSize(count * 30).containsOnly(200);
    }

    @Test
    @DisplayName("로그인 응답의 careerProfileFilled 는 관심 직무, 연차, 스킬이 모두 있을 때만 true 다")
    void careerProfileFilled() throws Exception {
        String email = "filled-" + suffix + "@example.com";
        jdbc.update(
                "update users set email = ?, password_hash = ? where id = ?",
                email,
                passwordEncoder.encode("Passw0rd!"),
                userId);
        String skill = "[{\"id\": %d}]".formatted(java);

        assertFilledOnLogin(email, false);
        save(userId, request("[]", "2", skill, "[]")).andExpect(status().isOk());
        assertFilledOnLogin(email, false);
        save(userId, request("[\"BACKEND\"]", "null", skill, "[]")).andExpect(status().isOk());
        assertFilledOnLogin(email, false);
        save(userId, request("[\"BACKEND\"]", "2", "[]", "[]")).andExpect(status().isOk());
        assertFilledOnLogin(email, false);
        // 신입(0년)도 연차를 적은 것이다.
        save(userId, request("[\"BACKEND\"]", "0", skill, "[]")).andExpect(status().isOk());
        assertFilledOnLogin(email, true);
    }

    private void assertFilledOnLogin(String email, boolean expected) throws Exception {
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": \"%s\", \"password\": \"Passw0rd!\"}".formatted(email)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.user.careerProfileFilled").value(expected));
    }

    private ResultActions load(Long id) throws Exception {
        return mockMvc.perform(get(URL).with(login(id)));
    }

    private ResultActions save(Long id, String request) throws Exception {
        return mockMvc.perform(put(URL).contentType(MediaType.APPLICATION_JSON)
                .content(request)
                .with(login(id)));
    }

    private RequestPostProcessor login(Long id) {
        return authentication(new UsernamePasswordAuthenticationToken(new LoginUser(id), null, List.of()));
    }

    private String body(ResultActions actions) throws Exception {
        return actions.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private String skills(Long skillId, Integer score) {
        return request("[\"BACKEND\"]", "2", "[{\"id\": %d, \"score\": %s}]".formatted(skillId, score), "[]");
    }

    private String request(String jobCategories, String careerYears, String skills, String regionIds) {
        return """
                {"jobCategories": %s, "careerYears": %s, "education": "BACHELOR", "skills": %s,
                 "companySizes": [], "regionIds": %s}
                """.formatted(jobCategories, careerYears, skills, regionIds);
    }

    private List<Integer> scores() {
        return jdbc.queryForList(
                "select score from career_profile_skills where user_id = ? order by skill_id", Integer.class, userId);
    }

    private void assertNothingSaved() {
        assertThat(jdbc.queryForObject("select count(*) from career_profiles where user_id = ?", Integer.class, userId))
                .isZero();
    }

    private Long insertVerifiedUser() {
        String email = UUID.randomUUID() + "@example.com";
        jdbc.update("insert into users (email, nickname, phone_verified_at) values (?, '커리어테스트', now(6))", email);
        Long id = jdbc.queryForObject("select id from users where email = ?", Long.class, email);
        userIds.add(id);
        return id;
    }

    private Long insertSkill(String name, Integer maxScore) {
        jdbc.update("insert into skills (name, max_score) values (?, ?)", name, maxScore);
        Long id = jdbc.queryForObject("select id from skills where name = ?", Long.class, name);
        skillIds.add(id);
        return id;
    }

    private Long regionId(String name) {
        return jdbc.queryForObject("select id from regions where name = ?", Long.class, name);
    }
}
